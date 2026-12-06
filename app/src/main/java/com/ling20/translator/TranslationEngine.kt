package com.ling20.translator

import java.util.function.BooleanSupplier

interface TranslationEngine {
    val isReady: Boolean
    val loadedModelName: String?

    fun translate(
        text: String,
        source: Language,
        target: Language,
    ): String

    fun translatePhotoLine(
        text: String,
        source: Language,
        target: Language,
        stopRequested: BooleanSupplier,
    ): String = translate(text, source, target)

}

class LlamaTranslationEngine : TranslationEngine {
    @Volatile
    private var ready: Boolean = false

    @Volatile
    private var modelName: String? = null

    override val isReady: Boolean
        get() = ready

    override val loadedModelName: String?
        get() = modelName

    fun loadModel(model: InstalledModel) {
        ready = false
        modelName = null
        LlamaNative.loadModel(model.file.absolutePath)
        modelName = model.displayName
        ready = true
    }

    fun unloadModel() {
        LlamaNative.unloadModel()
        ready = false
        modelName = null
    }

    override fun translate(text: String, source: Language, target: Language): String {
        check(ready) { "Локальная модель не загружена" }
        require(text.isNotBlank()) { "Введите текст для перевода" }
        require(source != target) { "Исходный язык и язык перевода должны отличаться" }

        fastKnownTranslation(text, source, target)?.let { return it }

        val chunkLimit = if (usesTranslateGemmaPrompt()) {
            TRANSLATEGEMMA_CHUNK_CHAR_LIMIT
        } else {
            DEFAULT_CHUNK_CHAR_LIMIT
        }

        return text
            .split('\n')
            .joinToString("\n") { line ->
                if (line.isBlank()) {
                    ""
                } else {
                    splitLongLine(line, chunkLimit).joinToString(" ") { chunk ->
                        translateChunk(chunk, source, target)
                    }
                }
            }
            .trimEnd()
    }

    override fun translatePhotoLine(
        text: String,
        source: Language,
        target: Language,
        stopRequested: BooleanSupplier,
    ): String {
        check(ready) { "Локальная модель не загружена" }
        return splitLongLine(text, TRANSLATEGEMMA_CHUNK_CHAR_LIMIT).joinToString(" ") { chunk ->
            val prompt = if (usesTranslateGemmaPrompt()) {
                "Translate the following ${source.promptName} text into ${target.promptName}. Return only the translation.\n\n$chunk"
            } else {
                "Translate from ${source.promptName} to ${target.promptName}. Return only the translation. " +
                    "Preserve numbers, units and names. /no_think\n\n$chunk"
            }
            val budget = (chunk.length * 2 + 32).coerceIn(48, MAX_OUTPUT_TOKENS)
            cleanModelOutput(LlamaNative.generate(prompt, budget, stopRequested))
        }
    }

    private fun translateChunk(text: String, source: Language, target: Language): String {
        val prompt = if (usesTranslateGemmaPrompt()) {
            TranslateGemmaPrompt.build(text, source, target)
        } else {
            TranslationPrompt.build(text, source, target)
        }
        val maxTokens = outputTokenBudget(text, target)
        val raw = LlamaNative.generate(prompt, maxTokens)
        val cleaned = cleanModelOutput(raw)
        check(cleaned.isNotBlank()) { "Модель вернула пустой перевод" }
        return cleaned
    }

    private fun usesTranslateGemmaPrompt(): Boolean =
        modelName?.contains("translategemma", ignoreCase = true) == true

    private fun outputTokenBudget(text: String, target: Language): Int {
        val estimated = when (target) {
            Language.RUSSIAN -> text.length * 3 / 2 + 96
            Language.ENGLISH -> text.length * 5 / 4 + 80
            Language.CHINESE -> text.length + 64
        }
        return estimated.coerceIn(MIN_OUTPUT_TOKENS, MAX_OUTPUT_TOKENS)
    }

    private fun splitLongLine(line: String, chunkLimit: Int): List<String> {
        if (line.length <= chunkLimit) return listOf(line.trim())

        val chunks = mutableListOf<String>()
        var remaining = line.trim()

        while (remaining.length > chunkLimit) {
            val minPreferredBreak = chunkLimit * 2 / 3
            var breakAt = -1

            for (index in chunkLimit downTo minPreferredBreak) {
                val previous = remaining[index - 1]
                val current = remaining[index]
                if (previous in SENTENCE_ENDINGS || current.isWhitespace()) {
                    breakAt = index
                    break
                }
            }

            if (breakAt < 0) breakAt = chunkLimit

            remaining.substring(0, breakAt)
                .trim()
                .takeIf { it.isNotEmpty() }
                ?.let(chunks::add)

            remaining = remaining.substring(breakAt).trimStart()
        }

        if (remaining.isNotEmpty()) chunks += remaining
        return chunks
    }

    private fun cleanModelOutput(raw: String): String {
        var result = raw.trim()
        if ("</think>" in result) {
            result = result.substringAfterLast("</think>").trim()
        }
        result = result
            .replace(Regex("(?s)<think>.*?</think>"), "")
            .trim()
        return result
    }

    private fun fastKnownTranslation(
        text: String,
        source: Language,
        target: Language,
    ): String? {
        val key = text
            .uppercase()
            .replace('Ё', 'Е')
            .replace(Regex("[-_/\\n\\r]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        return when (source to target) {
            Language.ENGLISH to Language.RUSSIAN -> when (key) {
                "AQUA SPRAY" -> "ВОДНЫЙ СПРЕЙ"
                "AQUA" -> "ВОДА"
                "SPRAY" -> "СПРЕЙ"
                "MOISTURIZING" -> "УВЛАЖНЯЮЩИЙ"
                "HYALURONIC ACID" -> "ГИАЛУРОНОВАЯ КИСЛОТА"
                else -> null
            }
            Language.RUSSIAN to Language.ENGLISH -> when (key) {
                "АКВА СПРЕЙ", "ВОДНЫЙ СПРЕЙ" -> "AQUA SPRAY"
                "УВЛАЖНЯЮЩИЙ" -> "MOISTURIZING"
                "ГИАЛУРОНОВАЯ КИСЛОТА", "ГИАЛУРОНОВОЙ КИСЛОТОЙ" -> "HYALURONIC ACID"
                else -> null
            }
            else -> null
        }
    }

    private companion object {
        const val DEFAULT_CHUNK_CHAR_LIMIT = 1000
        const val TRANSLATEGEMMA_CHUNK_CHAR_LIMIT = 700
        const val MIN_OUTPUT_TOKENS = 96
        const val MAX_OUTPUT_TOKENS = 1792
        val SENTENCE_ENDINGS = charArrayOf('.', '!', '?', '。', '！', '？', ';', ':')
    }
}

object ModelNotLoadedEngine : TranslationEngine {
    override val isReady: Boolean = false
    override val loadedModelName: String? = null

    override fun translate(text: String, source: Language, target: Language): String {
        error("Offline neural model is not loaded yet")
    }
}

object TranslationPrompt {
    fun build(text: String, source: Language, target: Language): String {
        val meaningInstruction = buildString {
            append("Translate meaning, not spelling. Do not transliterate ordinary words or product descriptors; transliterate only proper names or brands when necessary.")
            if (source == Language.ENGLISH && target == Language.RUSSIAN) {
                append(" Example: AQUA SPRAY means ВОДНЫЙ СПРЕЙ, not АКВА СПРИЙ.")
            }
        }
        return """
            You are an offline translation engine.
            Translate the text from ${source.promptName} to ${target.promptName}.
            Translate the entire supplied text from the first character to the last; do not stop early.
            $meaningInstruction
            Return only the translation. Do not explain, comment, summarize, or provide alternatives.
            Preserve brands, names, numbers, punctuation, tone, and line breaks where reasonable.
            Do not answer the text as a question; translate it literally and naturally.
            /no_think

            Text to translate:
            $text
        """.trimIndent()
    }
}

object TranslateGemmaPrompt {
    fun build(text: String, source: Language, target: Language): String {
        val meaningInstruction = buildString {
            append("Translate meaning, not spelling. Do not transliterate ordinary words or product descriptors; transliterate only proper names or brands when necessary.")
            if (source == Language.ENGLISH && target == Language.RUSSIAN) {
                append(" Example: AQUA SPRAY means ВОДНЫЙ СПРЕЙ, not АКВА СПРИЙ.")
            }
        }
        return """
            You are a professional ${source.promptName} (${source.code}) to ${target.promptName} (${target.code}) translator. Your goal is to accurately convey the meaning and nuances of the original ${source.promptName} text while adhering to ${target.promptName} grammar, vocabulary, and cultural sensitivities.
            $meaningInstruction
            Produce only the ${target.promptName} translation, without any additional explanations or commentary. Please translate the following ${source.promptName} text into ${target.promptName}:


            $text
        """.trimIndent()
    }
}
