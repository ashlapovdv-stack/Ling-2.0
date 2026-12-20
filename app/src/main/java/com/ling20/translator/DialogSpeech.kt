package com.ling20.translator

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import java.io.File
import java.util.function.BooleanSupplier

internal object SpeechNative {
    init { System.loadLibrary("ling_llama") }

    external fun open(model: String, vad: String): Long
    external fun probability(handle: Long, frame: FloatArray, reset: Boolean): Float
    external fun decode(handle: Long, audio: FloatArray, first: String, second: String,
                        cancelled: BooleanSupplier): ByteArray
    external fun close(handle: Long)
}

internal const val FRAME = 512 // 32 ms of 16 kHz mono PCM, one Silero frame
private const val RATE = 16000
private const val LEAD = 10
private const val END_SILENCE = 23

/** Keep the start of the first word, ignore isolated peaks and wait through short pauses. */
internal class SpeechWindow {
    private val lead = FloatArray(LEAD * FRAME)
    private var cursor = 0
    private var consecutive = 0
    private var quiet = 0
    private var length = 0
    private var audio: FloatArray? = null
    val started get() = audio != null

    fun push(frame: FloatArray, probability: Float): FloatArray? {
        require(frame.size == FRAME)
        val buffer = audio
        if (buffer == null) {
            frame.copyInto(lead, cursor)
            cursor = (cursor + FRAME) % lead.size
            consecutive = if (probability >= 0.55f) consecutive + 1 else 0
            if (consecutive >= 3) {
                val recording = FloatArray(RATE * 25)
                lead.copyInto(recording, 0, cursor)
                lead.copyInto(recording, lead.size - cursor, 0, cursor)
                audio = recording
                length = lead.size
            }
            return null
        }
        check(length + FRAME <= buffer.size) { "Реплика длиннее 25 секунд. Разделите её на две части." }
        frame.copyInto(buffer, length)
        length += FRAME
        quiet = if (probability < 0.35f) quiet + 1 else 0
        return if (quiet >= END_SILENCE) buffer.copyOf(length) else null
    }
}

internal data class SpokenLine(val language: Language, val text: String)

internal val speechAssets = listOf("ggml-tiny-q5_1.bin", "ggml-silero-v6.2.0.bin")

// Only the signed app assets are copied. The cache contains weights, never recordings.
private fun Context.speechAsset(name: String): String {
    val dest = File(cacheDir, name)
    if (!dest.isFile) {
        val temp = File.createTempFile("ling-model", ".part", cacheDir)
        try {
            assets.open("models/$name").use { input ->
                temp.outputStream().use { output -> input.copyTo(output, 65536) }
            }
            check(temp.renameTo(dest) || dest.isFile) { "Не удалось подготовить распознавание речи." }
        } finally {
            temp.delete()
        }
    }
    return dest.absolutePath
}

/** Single owner on the worker dispatcher. A cancelled decode exits before close can free it. */
internal class DialogSpeech(private val context: Context) : AutoCloseable {
    private var handle = SpeechNative.open(
        context.speechAsset(speechAssets[0]),
        context.speechAsset(speechAssets[1]),
    )

    private val simplified by lazy {
        if (Build.VERSION.SDK_INT >= 29) runCatching {
            android.icu.text.Transliterator.getInstance("Traditional-Simplified")
        }.getOrNull() else null
    }

    suspend fun record(onListening: suspend (Boolean) -> Unit): FloatArray {
        val job = currentCoroutineContext()
        job.ensureActive()
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            "Разрешите доступ к микрофону в настройках Ling."
        }
        val channel = AudioFormat.CHANNEL_IN_MONO
        val format = AudioFormat.ENCODING_PCM_16BIT
        val minimum = AudioRecord.getMinBufferSize(RATE, channel, format)
        check(minimum > 0) { "Не удалось выбрать формат микрофона." }
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
            RATE, channel, format, maxOf(minimum, FRAME * 2 * 12))
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED) { "Микрофон недоступен." }
            val window = SpeechWindow()
            val raw = ShortArray(FRAME)
            val pcm = FloatArray(FRAME)
            var reset = true
            job.ensureActive()
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Микрофон занят." }
            onListening(false)
            while (true) {
                var count = 0
                while (count < FRAME) {
                    job.ensureActive()
                    val read = recorder.read(raw, count, FRAME - count, AudioRecord.READ_BLOCKING)
                    check(read > 0) { "Микрофон отключён. Попробуйте ещё раз." }
                    count += read
                }
                for (i in pcm.indices) pcm[i] = raw[i] / 32768f
                val wasSpeaking = window.started
                val p = SpeechNative.probability(handle, pcm, reset)
                reset = false
                val complete = window.push(pcm, p)
                if (!wasSpeaking && window.started) onListening(true)
                if (complete != null) return complete
            }
        } finally {
            try {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            } finally {
                recorder.release()
            }
        }
    }

    suspend fun recognize(pcm: FloatArray, first: Language, second: Language): SpokenLine? {
        val job = currentCoroutineContext()
        job.ensureActive()
        val decoded = SpeechNative.decode(handle, pcm, first.code, second.code) { !job.isActive }
            .toString(Charsets.UTF_8)
        job.ensureActive()
        val language = listOf(first, second).firstOrNull { it.code == decoded.substringBefore('\n') }
            ?: return null
        val text = decoded.substringAfter('\n', "").trim()
        if (text.none { it.isLetterOrDigit() }) return null
        val normalized = if (language == Language.CHINESE && Build.VERSION.SDK_INT >= 29)
            simplified?.transliterate(text) ?: text else text
        return SpokenLine(language, normalized)
    }

    override fun close() {
        SpeechNative.close(handle)
        handle = 0
    }
}
