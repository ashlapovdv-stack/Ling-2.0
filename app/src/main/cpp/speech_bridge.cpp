#include <jni.h>
#include "whisper.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

// Each conversation owns one decoder and one recurrent VAD. Access is serialized
// by the recording coroutine. No PCM or transcripts are written to disk or logs.
namespace {
struct Decoder {
    whisper_context * speech = nullptr;
    whisper_vad_context * vad = nullptr;
    ~Decoder() {
        if (vad) whisper_vad_free(vad);
        if (speech) whisper_free(speech);
    }
};

std::string utf(JNIEnv * env, jstring value) {
    const char * chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) throw std::runtime_error("String unavailable");
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

void fail(JNIEnv * env, const char * message) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
}

struct Cancellation {
    JNIEnv * env;
    jobject test;
    jmethodID method;
    bool stopped() const {
        if (env->ExceptionCheck()) return true;
        const jboolean cancelled = env->CallBooleanMethod(test, method);
        return env->ExceptionCheck() || cancelled == JNI_TRUE;
    }
};

std::string transcribe(whisper_context * ctx, const std::vector<float> & audio,
                       const std::string & first, const std::string & second, Cancellation & stop) {
    constexpr int threads = 4;
    auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = threads;
    params.no_context = true;
    params.translate = false;
    params.single_segment = true;
    params.no_timestamps = true;
    params.print_progress = params.print_realtime = params.print_timestamps = false;
    params.greedy.best_of = 1;
    params.temperature_inc = 0;
    params.suppress_nst = true;
    params.abort_callback = [](void * ptr) { return static_cast<Cancellation *>(ptr)->stopped(); };
    params.abort_callback_user_data = &stop;
    if (stop.stopped()) return {};
    if (whisper_pcm_to_mel(ctx, audio.data(), static_cast<int>(audio.size()), threads) != 0)
        throw std::runtime_error("Audio encoding failed");

    const int left = whisper_lang_id(first.c_str());
    const int right = whisper_lang_id(second.c_str());
    if (left < 0 || right < 0) throw std::runtime_error("Unsupported speech language");
    int chosen = left;
    if (left != right) {
        std::vector<float> scores(whisper_lang_max_id() + 1);
        int top = whisper_lang_auto_detect(ctx, 0, threads, scores.data());
        if (top < 0) throw std::runtime_error("Speech language detection failed");
        chosen = scores[right] > scores[left] ? right : left;
        // Don't force unrelated speech or uncertain noise into the selected pair.
        if (scores[chosen] < 0.02f && scores[top] > 0.75f) return {};
    }
    if (stop.stopped()) return {};
    params.language = whisper_lang_str(chosen);
    // Reuse the mel spectrogram above. Zero samples means it is already set.
    const int result = whisper_full(ctx, params, nullptr, 0);
    if (stop.stopped()) return {};
    if (result != 0) throw std::runtime_error("Speech decoding failed");
    std::string text;
    for (int i = 0; i < whisper_full_n_segments(ctx); ++i) {
        if (whisper_full_get_segment_no_speech_prob(ctx, i) > 0.85f) continue;
        text += whisper_full_get_segment_text(ctx, i);
    }
    if (text.empty()) return {};
    return std::string(params.language) + "\n" + text;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_ling20_translator_SpeechNative_open(JNIEnv * env, jobject, jstring model, jstring vad) {
    try {
        static std::once_flag setup;
        std::call_once(setup, [] { whisper_log_set([](ggml_log_level, const char *, void *) {}, nullptr); });
        auto decoder = std::make_unique<Decoder>();
        auto options = whisper_context_default_params();
        options.use_gpu = false;
        decoder->speech = whisper_init_from_file_with_params(utf(env, model).c_str(), options);
        auto gate = whisper_vad_default_context_params();
        gate.use_gpu = false;
        gate.n_threads = 1;
        decoder->vad = whisper_vad_init_from_file_with_params(utf(env, vad).c_str(), gate);
        if (!decoder->speech || !decoder->vad) throw std::runtime_error("Speech model unavailable");
        return reinterpret_cast<jlong>(decoder.release());
    } catch (const std::exception & e) {
        fail(env, e.what());
        return 0;
    }
}

extern "C" JNIEXPORT jfloat JNICALL
Java_com_ling20_translator_SpeechNative_probability(JNIEnv * env, jobject, jlong handle,
                                                    jfloatArray frame, jboolean reset) {
    try {
        std::array<float, 512> pcm;
        if (!handle || env->GetArrayLength(frame) != pcm.size()) throw std::runtime_error("Bad speech frame");
        env->GetFloatArrayRegion(frame, 0, pcm.size(), pcm.data());
        auto vad = reinterpret_cast<Decoder *>(handle)->vad;
        if (reset) whisper_vad_reset_state(vad);
        if (!whisper_vad_detect_speech_no_reset(vad, pcm.data(), pcm.size()) || whisper_vad_n_probs(vad) != 1)
            throw std::runtime_error("Speech detection failed");
        return whisper_vad_probs(vad)[0];
    } catch (const std::exception & e) {
        fail(env, e.what());
        return 0;
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_ling20_translator_SpeechNative_decode(JNIEnv * env, jobject, jlong handle, jfloatArray audio,
                                              jstring first, jstring second, jobject cancelled) {
    try {
        int length = env->GetArrayLength(audio);
        if (!handle || length <= 0 || length > WHISPER_SAMPLE_RATE * 30)
            throw std::runtime_error("Bad recording length");
        std::vector<float> samples(length);
        env->GetFloatArrayRegion(audio, 0, length, samples.data());
        Cancellation stop{env, cancelled, env->GetMethodID(env->GetObjectClass(cancelled), "getAsBoolean", "()Z")};
        if (!stop.method) return nullptr;
        auto text = transcribe(reinterpret_cast<Decoder *>(handle)->speech, samples,
                               utf(env, first), utf(env, second), stop);
        if (env->ExceptionCheck()) return nullptr;
        auto bytes = env->NewByteArray(static_cast<jsize>(text.size()));
        if (bytes && !text.empty()) env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(text.size()),
                                                            reinterpret_cast<const jbyte *>(text.data()));
        return bytes;
    } catch (const std::exception & e) {
        fail(env, e.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_ling20_translator_SpeechNative_close(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<Decoder *>(handle);
}
