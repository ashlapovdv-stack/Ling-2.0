package com.ling20.translator

import java.util.Locale

internal data class VoiceOption(
    val name: String,
    val locale: Locale,
    val quality: Int,
    val latency: Int,
    val needsNetwork: Boolean,
    val missingFiles: Boolean,
)

internal fun List<VoiceOption>.availableFor(locale: Locale) = filter {
    !it.needsNetwork && !it.missingFiles && it.locale.language.equals(locale.language, ignoreCase = true)
}.sortedWith(
    compareByDescending<VoiceOption> { it.locale.country.equals(locale.country, ignoreCase = true) }
        .thenByDescending { it.quality }
        .thenBy { it.latency }
        .thenBy { it.name },
)

internal fun List<VoiceOption>.selectedVoice(preference: String?) =
    firstOrNull { it.name == preference } ?: firstOrNull()

internal const val MIN_RATE = 5
internal const val MAX_RATE = 20
internal const val NORMAL_RATE = 10

internal fun rateLabel(tenths: Int) = "${tenths / 10},${tenths % 10}×"
internal fun Language.ttsLocale(): Locale = when (this) {
    Language.RUSSIAN -> Locale.forLanguageTag("ru-RU")
    Language.ENGLISH -> Locale.US
    Language.CHINESE -> Locale.SIMPLIFIED_CHINESE
}

internal fun Language.russianName(): String = when (this) {
    Language.RUSSIAN -> "Русский"
    Language.ENGLISH -> "Английский"
    Language.CHINESE -> "Китайский"
}

internal fun Language.sample() = when (this) {
    Language.RUSSIAN -> "Здравствуйте! Как прошла ваша поездка?"
    Language.ENGLISH -> "Hello! How was your trip?"
    Language.CHINESE -> "你好！你的旅行怎么样？"
}
