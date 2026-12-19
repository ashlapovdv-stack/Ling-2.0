package com.ling20.translator

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun rememberOfflineTextToSpeech(): OfflineTextToSpeech {
    val context = LocalContext.current
    val controller = remember { OfflineTextToSpeech(context.applicationContext) }

    DisposableEffect(controller) {
        onDispose { controller.shutdown() }
    }

    return controller
}

internal class OfflineTextToSpeech(
    private val context: Context,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private val ready = CompletableDeferred<Boolean>()
    private var initialized = false
    private var finalId: String? = null
    private var playback: CompletableDeferred<Boolean>? = null

    var activeRequestId by mutableStateOf<String?>(null)
        private set

    init {
        engine = TextToSpeech(context) { status ->
            mainHandler.post {
                val tts = engine
                if (tts == null || status != TextToSpeech.SUCCESS) {
                    ready.complete(false)
                } else {
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) = complete(utteranceId, true)
                        override fun onStop(utteranceId: String?, interrupted: Boolean) = complete(utteranceId, false)
                        @Deprecated("Required by the Android listener")
                        override fun onError(utteranceId: String?) = complete(utteranceId, false)
                    })
                    initialized = true
                    ready.complete(true)
                }
            }
        }
    }

    private fun complete(id: String?, success: Boolean) {
        mainHandler.post {
            val last = finalId ?: return@post
            if (id == null || id.substringBeforeLast('_') != last.substringBeforeLast('_')) return@post
            if (!success) stop() else if (id == last) {
                finalId = null
                activeRequestId = null
                playback?.complete(true)
                playback = null
            }
        }
    }

    fun toggleSpeak(requestId: String, text: String, language: Language) {
        if (activeRequestId == requestId) {
            stop()
            return
        }
        if (!ready.isCompleted) {
            show("Озвучивание ещё запускается. Попробуйте ещё раз.")
            return
        }
        start(requestId, text, language)?.let(::show)
    }

    /** Return only when the speaker is silent. The microphone stays closed while awaiting this. */
    suspend fun speakAndWait(requestId: String, text: String, language: Language): String? {
        if (withTimeoutOrNull(4500) { ready.await() } != true)
            return "Озвучивание недоступно. Проверьте синтез речи Android."
        val completion = CompletableDeferred<Boolean>()
        start(requestId, text, language, completion)?.let { return it }
        return try {
            val ok = withTimeoutOrNull(10000L + text.length * 350L) { completion.await() }
            if (ok == true) null else "Не удалось озвучить перевод. Проверьте голос Android."
        } finally {
            if (playback === completion) stop()
        }
    }

    fun stop() {
        finalId = null
        activeRequestId = null
        playback?.complete(false)
        playback = null
        engine?.stop()
    }

    private fun start(
        requestId: String,
        text: String,
        language: Language,
        completion: CompletableDeferred<Boolean>? = null,
    ): String? {
        if (text.isBlank()) return "Нет текста для озвучивания."
        val tts = engine?.takeIf { initialized } ?: return "Синтез речи недоступен на этом устройстве."
        val locale = language.ttsLocale()
        val voice = runCatching {
            tts.voices
                ?.asSequence()
                ?.filter { candidate ->
                    !candidate.isNetworkConnectionRequired &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in candidate.features.orEmpty() &&
                        candidate.locale.language.equals(locale.language, ignoreCase = true)
                }
                ?.sortedWith(
                    compareByDescending<android.speech.tts.Voice> {
                        it.locale.country.equals(locale.country, ignoreCase = true)
                    }.thenByDescending { it.quality }
                        .thenBy { it.latency },
                )
                ?.firstOrNull()
        }.getOrNull()

        if (voice == null) return "Не установлен офлайн-голос Android для языка «${language.displayName}»."
        stop()
        if (tts.setVoice(voice) == TextToSpeech.ERROR) return "Не удалось включить голос «${language.displayName}»."
        tts.setSpeechRate(1.0f)
        val chunks = splitForSpeech(text, TextToSpeech.getMaxSpeechInputLength())
        val prefix = "ling_tts_${System.nanoTime()}_"
        finalId = prefix + chunks.lastIndex
        activeRequestId = requestId
        playback = completion
        chunks.forEachIndexed { index, chunk ->
            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            if (tts.speak(chunk, mode, null, prefix + index) == TextToSpeech.ERROR) {
                stop()
                return "Не удалось озвучить текст."
            }
        }
        return null
    }

    fun shutdown() {
        ready.complete(false)
        stop()
        engine?.shutdown()
        engine = null
    }

    private fun show(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}

private fun Language.ttsLocale(): Locale = when (this) {
    Language.RUSSIAN -> Locale("ru", "RU")
    Language.ENGLISH -> Locale.US
    Language.CHINESE -> Locale.SIMPLIFIED_CHINESE
}

private fun splitForSpeech(text: String, platformLimit: Int): List<String> {
    val limit = platformLimit.coerceAtMost(3500).coerceAtLeast(500)
    val chunks = mutableListOf<String>()
    var remaining = text.trim()

    while (remaining.length > limit) {
        val minimumBreak = limit * 2 / 3
        var breakAt = -1

        for (index in limit downTo minimumBreak) {
            val previous = remaining[index - 1]
            val current = remaining[index]
            if (
                previous in charArrayOf('.', '!', '?', '。', '！', '？', ';', ':', '\n') ||
                current.isWhitespace()
            ) {
                breakAt = index
                break
            }
        }

        if (breakAt < 0) breakAt = limit
        remaining.substring(0, breakAt).trim().takeIf { it.isNotEmpty() }?.let(chunks::add)
        remaining = remaining.substring(breakAt).trimStart()
    }

    if (remaining.isNotEmpty()) chunks += remaining
    return chunks
}
