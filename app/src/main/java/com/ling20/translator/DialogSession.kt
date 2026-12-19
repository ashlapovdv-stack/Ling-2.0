package com.ling20.translator

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class DialogLanguages(val first: Language, val second: Language) {
    init { require(first != second) }

    fun other(source: Language): Language = when (source) {
        first -> second
        second -> first
        else -> error("Язык не входит в выбранную пару.")
    }
    fun swap() = DialogLanguages(second, first)
    fun choose(left: Boolean, chosen: Language) = when {
        chosen == (if (left) second else first) -> swap()
        left -> copy(first = chosen)
        else -> copy(second = chosen)
    }
}

internal data class DialogLine(
    val speech: SpokenLine,
    val target: Language,
    val translation: String,
    val left: Boolean,
)

// Keep the conversation across navigation and rotations. Never persist private speech to history.
internal class DialogBook : ViewModel() {
    var languages by mutableStateOf(DialogLanguages(Language.RUSSIAN, Language.ENGLISH))
    var sound by mutableStateOf(true)
    val lines = mutableStateListOf<DialogLine>()
    var draft by mutableStateOf<SpokenLine?>(null)

    fun append(line: DialogLine, replacing: DialogLine? = null) {
        val index = lines.indexOfFirst { it === replacing }
        if (index >= 0) lines[index] = line else {
            if (lines.size == 100) lines.removeAt(0)
            lines.add(line)
        }
        draft = null
    }
}

/** Playback must finish before the next record call. Consecutive turns can have the same language. */
internal suspend fun runDialog(
    languages: DialogLanguages,
    continuous: Boolean,
    listen: suspend () -> SpokenLine?,
    translate: suspend (SpokenLine, Language) -> String,
    present: suspend (DialogLine) -> Unit,
) {
    do {
        currentCoroutineContext().ensureActive()
        val input = listen()
        if (input == null || input.text.isBlank()) {
            if (!continuous) error("Не удалось распознать фразу. Повторите ещё раз.")
            continue
        }
        val target = languages.other(input.language)
        currentCoroutineContext().ensureActive()
        val output = translate(input, target).trim()
        check(output.isNotEmpty()) { "Перевод получился пустым. Повторите фразу." }
        currentCoroutineContext().ensureActive()
        present(DialogLine(input, target, output, input.language == languages.first))
    } while (continuous)
}

internal enum class DialogPhase(val title: String) {
    IDLE(""), STARTING("Подготовка…"), LISTENING("Слушаю"), RECORDING("Идёт запись"),
    DECODING("Распознаю…"), TRANSLATING("Перевожу…"), SPEAKING("Озвучиваю"),
    IMPORTING("Устанавливаю пакеты…"),
}

internal class DialogSession(
    private val context: Context,
    private val scope: CoroutineScope,
    private val book: DialogBook,
    private val engine: TranslationEngine,
    private val tts: OfflineTextToSpeech,
) {
    private val packs = CameraPacks(context)
    private var task: Job? = null
    var phase by mutableStateOf(DialogPhase.IDLE)
        private set
    var notice by mutableStateOf<String?>(null)
    var current by mutableStateOf<SpokenLine?>(null)
        private set
    var missing by mutableStateOf(missingDirections())
        private set
    val busy get() = phase != DialogPhase.IDLE

    private fun missingDirections(): List<String> = listOf("en-ru" to "на русский", "ru-en" to "с русского")
        .filter { packs.missing(it.first) }.map { it.second }

    private fun launch(initial: DialogPhase, action: suspend () -> Unit) {
        if (busy) return
        val previous = task
        notice = null
        phase = initial
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                previous?.join()
                action()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                notice = when (e) {
                    is SecurityException -> "Нет доступа. Проверьте разрешения Ling."
                    is java.io.IOException -> "Не удалось прочитать файл. Проверьте его и свободное место."
                    else -> e.message ?: "Не удалось продолжить диалог."
                }
                current?.let { book.draft = it }
            } finally {
                if (task === currentCoroutineContext()[Job]) {
                    current = null
                    phase = DialogPhase.IDLE
                    task = null
                }
            }
        }
        task = job
        job.start()
    }

    fun stop() {
        task?.cancel()
        tts.stop()
        current?.let { book.draft = it }
        current = null
        phase = DialogPhase.IDLE
    }

    fun install(uri: Uri) = launch(DialogPhase.IMPORTING) {
        try {
            withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()
                packs.install(uri) { job.ensureActive() }
            }
        } finally {
            missing = missingDirections()
        }
        notice = if (missing.isEmpty()) "Языковые пакеты установлены." else "Остался пакет для перевода ${missing.first()}."
    }

    fun replay(line: SpokenLine) = launch(DialogPhase.SPEAKING) {
        notice = tts.speakAndWait("replay", line.text, line.language)
    }

    fun begin(forced: Language? = null, typed: SpokenLine? = null, replacing: DialogLine? = null) = launch(DialogPhase.STARTING) {
        val pair = when {
            replacing == null -> book.languages
            replacing.left -> DialogLanguages(replacing.speech.language, replacing.target)
            else -> DialogLanguages(replacing.target, replacing.speech.language)
        }
        val continuous = forced == null && typed == null
        withContext(Dispatchers.Default) {
            val speech = if (typed == null) DialogSpeech(context) else null
            speech.use {
                FastCameraTranslation(packs).use { fast ->
                    runDialog(pair, continuous,
                        listen = {
                            typed ?: capture(checkNotNull(speech), pair, forced)
                        },
                        translate = { input, target ->
                            onMain {
                                current = input
                                phase = DialogPhase.TRANSLATING
                            }
                            val job = currentCoroutineContext()
                            if (cameraRoute(input.language, target).none(packs::missing)) {
                                fast.translate(input.text, input.language, target)
                            } else {
                                check(engine.isReady) { "Откройте языковые пакеты и установите ZIP для диалога." }
                                engine.translatePhotoLine(input.text, input.language, target) { !job.isActive }
                            }
                        },
                        present = { line ->
                            onMain {
                                current = null
                                book.append(line, replacing)
                                if (book.sound) {
                                    phase = DialogPhase.SPEAKING
                                    val error = tts.speakAndWait("dialog", line.translation, line.target)
                                    if (error != null && book.sound) notice = error
                                    if (continuous) {
                                        // Let the last samples leave the speaker before opening a fresh recorder.
                                        delay(300)
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    private suspend fun capture(
        speech: DialogSpeech,
        pair: DialogLanguages,
        forced: Language?,
    ): SpokenLine? {
        val pcm = speech.record { speaking ->
            onMain {
                phase = if (speaking) DialogPhase.RECORDING else DialogPhase.LISTENING
                if (speaking) notice = null
            }
        }
        onMain { phase = DialogPhase.DECODING }
        val input = speech.recognize(pcm, forced ?: pair.first, forced ?: pair.second)
        if (input == null) onMain { notice = "Не расслышал. Повторите фразу." }
        return input
    }

    private suspend fun onMain(block: suspend () -> Unit) = withContext(Dispatchers.Main.immediate) {
        currentCoroutineContext().ensureActive()
        block()
    }
}
