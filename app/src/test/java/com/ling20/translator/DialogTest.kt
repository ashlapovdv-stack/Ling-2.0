package com.ling20.translator

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class DialogTest {
    private val ru = Language.RUSSIAN
    private val en = Language.ENGLISH
    private val zh = Language.CHINESE
    private val pair = DialogLanguages(ru, en)

    @Test fun changingLanguagesKeepsDistinctDirections() {
        for (a in Language.entries) for (b in Language.entries) {
            if (a == b) continue
            val languages = DialogLanguages(a, b)
            assertEquals(b, languages.other(a))
            assertEquals(a, languages.other(b))
            assertEquals(languages.swap(), languages.choose(true, b))
            assertEquals(languages.swap(), languages.choose(false, a))
            assertEquals(languages, languages.swap().swap())
        }
        assertEquals(DialogLanguages(zh, en), pair.choose(true, zh))
        assertThrows(IllegalStateException::class.java) { pair.other(zh) }
    }

    @Test fun noSpeechOrShortNoiseDoesNotOpenUtterance() {
        val window = SpeechWindow()
        repeat(1500) {
            assertNull(window.push(FloatArray(FRAME), if (it % 5 == 0) 0.9f else 0f))
        }
        assertFalse(window.started)
    }

    @Test fun retainsFirstWordAndDoesNotSplitBriefHesitation() {
        val window = SpeechWindow()
        val frame = FloatArray(FRAME) { 0.3f }
        repeat(13) { window.push(FloatArray(FRAME), 0f) }
        repeat(6) { window.push(frame, 0.9f) }
        assertTrue(window.started)
        repeat(14) { assertNull(window.push(FloatArray(FRAME), 0f)) }
        repeat(5) { assertNull(window.push(frame, 0.8f)) }
        repeat(22) { assertNull(window.push(FloatArray(FRAME), 0f)) }
        val finished = checkNotNull(window.push(FloatArray(FRAME), 0f))
        assertEquals(11 * FRAME, finished.count { it == 0.3f })
        assertEquals(0f, finished.first(), 0f)
    }

    @Test fun overlongSpeechIsNotReportedAsACompleteTurn() {
        val window = SpeechWindow()
        val frame = FloatArray(FRAME)
        assertThrows(IllegalStateException::class.java) { repeat(800) { window.push(frame, 1f) } }
    }

    @Test fun autoWaitsForPlaybackAndAllowsTheSamePersonToContinue() = runBlocking {
        val spoken = mutableListOf(null, SpokenLine(ru, "Добрый день"), SpokenLine(ru, "Я здесь"), SpokenLine(en, "Welcome"))
        val turns = mutableListOf<DialogLine>()
        val started = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val all = CompletableDeferred<Unit>()
        val job = launch {
            runDialog(pair, true, listen = { spoken.removeAt(0) }, translate = { line, to ->
                assertNotEquals(line.language, to)
                line.text.reversed()
            }, present = {
                turns += it
                if (turns.size == 1) {
                    started.complete(Unit)
                    finished.await()
                }
                if (turns.size == 3) {
                    all.complete(Unit)
                    kotlinx.coroutines.awaitCancellation()
                }
            })
        }
        withTimeout(3000) {
            started.await()
            assertEquals(2, spoken.size)
            finished.complete(Unit)
            all.await()
        }
        job.cancelAndJoin()
        assertEquals(listOf(en, en, ru), turns.map { it.target })
        assertEquals(listOf(true, true, false), turns.map { it.left })
    }

    @Test fun stopDuringTranslationCannotEmitLateTextOrSound() = runBlocking {
        var published = false
        val entered = CompletableDeferred<Unit>()
        val job = launch {
            runDialog(pair, true, { SpokenLine(en, "Please wait") }, { _, _ ->
                entered.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }, { published = true })
        }
        withTimeout(3000) { entered.await() }
        job.cancelAndJoin()
        assertFalse(published)
    }

    @Test fun manualInputIsOneTurnOnly() = runBlocking {
        var listens = 0
        val lines = mutableListOf<DialogLine>()
        runDialog(DialogLanguages(ru, zh), false, { listens++; SpokenLine(zh, "你好") },
            { line, _ -> line.text }, { lines += it })
        assertEquals(1, listens)
        assertEquals(ru, lines.single().target)
    }

    @Test fun emptyTranslationDoesNotCreateAMessage() {
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                runDialog(pair, false, { SpokenLine(ru, "Тест") }, { _, _ -> "   " }, { fail() })
            }
        }
    }

    @Test fun correctionOnlyReplacesTheSelectedOccurrence() {
        val book = DialogBook()
        val line = DialogLine(SpokenLine(en, "time"), ru, "время", false)
        val repeated = line.copy()
        book.append(line)
        book.append(repeated)
        val changed = line.copy(speech = SpokenLine(en, "day"), translation = "день")
        book.append(changed, repeated)
        assertSame(line, book.lines.first())
        assertEquals(changed, book.lines.last())
        repeat(150) { book.append(line.copy()) }
        assertEquals(100, book.lines.size)
    }
}
