package com.ling20.translator

import android.graphics.Rect
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

data class CameraTranslatedBlock(
    val rect: Rect,
    val originalText: String,
    val translatedText: String,
)

private data class CameraTranslationCandidate(
    val order: Int,
    val rect: Rect,
    val text: String,
    val source: Language,
)

private data class CameraScriptProfile(
    val cyrillic: Int,
    val latin: Int,
    val han: Int,
) {
    val letters: Int
        get() = cyrillic + latin + han
}

internal data class PhotoTranslation(val blocks: List<CameraTranslatedBlock>, val missedGroups: Int)

internal suspend fun translateCameraOcrBlocks(
    engine: TranslationEngine,
    result: CameraOcrResult,
    explicitSource: Language?,
    target: Language,
): PhotoTranslation = withContext(Dispatchers.Default) {
    check(engine.isReady) { "Локальная модель не загружена" }

    val candidates = result.lines.mapIndexedNotNull { index, line ->
        val clean = line.best.text.trim()
        val source = explicitSource ?: detectCameraBlockLanguage(cameraScriptProfile(clean))
        if (source == null || source == target || clean.none(Char::isLetter)) return@mapIndexedNotNull null
        CameraTranslationCandidate(index, line.rect, clean, source)
    }

    val translatedByOrder = mutableMapOf<Int, CameraTranslatedBlock>()
    var lastFailure: Throwable? = null
    var attempted = 0

    candidates.groupBy { it.source }.forEach { (source, sourceCandidates) ->
        val groups = buildCameraTranslationGroups(sourceCandidates)
        if (groups.isEmpty()) return@forEach

        attempted += groups.size
        val sourceTexts = groups.map { chunk ->
            chunk.joinToString("\n") { it.text }
        }

        val batchOutputs: List<String>? = runCatching {
            if (sourceTexts.size == 1) {
                listOf(engine.translate(sourceTexts.first(), source, target))
            } else {
                engine.translateBatch(
                    texts = sourceTexts,
                    source = source,
                    target = target,
                )
            }
        }.onFailure { error ->
            lastFailure = error
        }.getOrNull()

        val unresolved = mutableListOf<Int>()
        groups.forEachIndexed { index, chunk ->
            val sourceText = sourceTexts[index]
            val output = batchOutputs
                ?.getOrNull(index)
                ?.let(::cleanCameraTranslation)
                .orEmpty()

            if (isUsableCameraTranslation(output, sourceText, target)) {
                addTranslatedChunk(
                    destination = translatedByOrder,
                    chunk = chunk,
                    sourceText = sourceText,
                    output = output,
                )
            } else {
                unresolved += index
            }
        }

        // Batch markers are not fully reliable with small local models. Retry only
        // the rejected spatial groups, never every OCR line. This gives Chinese a
        // real translation fallback without returning to dozens of generations.
        unresolved.forEach { index ->
            val chunk = groups[index]
            val sourceText = sourceTexts[index]
            runCatching {
                engine.translate(sourceText, source, target).trim()
            }.onSuccess { rawOutput ->
                val output = cleanCameraTranslation(rawOutput)
                if (isUsableCameraTranslation(output, sourceText, target)) {
                    addTranslatedChunk(
                        destination = translatedByOrder,
                        chunk = chunk,
                        sourceText = sourceText,
                        output = output,
                    )
                }
            }.onFailure { error ->
                lastFailure = error
            }
        }
    }

    if (translatedByOrder.isEmpty() && attempted > 0 && lastFailure != null) {
        throw lastFailure!!
    }

    val translated = translatedByOrder
        .toSortedMap()
        .values
        .toList()

    PhotoTranslation(translated, attempted - translated.size)
}

private fun addTranslatedChunk(
    destination: MutableMap<Int, CameraTranslatedBlock>,
    chunk: List<CameraTranslationCandidate>,
    sourceText: String,
    output: String,
) {
    if (chunk.isEmpty()) return
    val first = chunk.minBy { it.order }
    destination[first.order] = CameraTranslatedBlock(
        rect = unionCameraRects(chunk.map { it.rect }),
        originalText = sourceText,
        translatedText = output,
    )
}

private fun buildCameraTranslationGroups(
    candidates: List<CameraTranslationCandidate>,
): List<List<CameraTranslationCandidate>> {
    val sorted = candidates.sortedWith(
        compareBy<CameraTranslationCandidate> { it.rect.top }.thenBy { it.rect.left },
    )
    if (sorted.isEmpty()) return emptyList()

    val groups = mutableListOf<MutableList<CameraTranslationCandidate>>()
    for (line in sorted) {
        val group = groups.lastOrNull()
        val previous = group?.lastOrNull()?.rect
        val gap = previous?.let { line.rect.top - it.bottom }
        if (group != null && previous != null && gap != null &&
            gap in 0..min(previous.height(), line.rect.height()) &&
            kotlin.math.abs(line.rect.left - previous.left) < min(previous.height(), line.rect.height()) &&
            group.size < 4) {
            group.add(line)
        } else groups.add(mutableListOf(line))
    }
    return groups
}

private fun unionCameraRects(rects: List<Rect>): Rect {
    if (rects.isEmpty()) return Rect()
    val result = Rect(rects.first())
    rects.drop(1).forEach(result::union)
    return result
}

private fun cameraScriptProfile(text: String): CameraScriptProfile {
    var cyrillic = 0
    var latin = 0
    var han = 0
    text.forEach { char ->
        when {
            char in '\u0400'..'\u04FF' -> cyrillic++
            char in '\u4E00'..'\u9FFF' -> han++
            char.isLetter() && char.code < 0x0250 -> latin++
        }
    }
    return CameraScriptProfile(cyrillic = cyrillic, latin = latin, han = han)
}

private fun detectCameraBlockLanguage(profile: CameraScriptProfile): Language? {
    if (profile.letters == 0) return null

    if (profile.han >= 1 && profile.han * 2 >= max(profile.latin, profile.cyrillic)) {
        return Language.CHINESE
    }

    if (profile.cyrillic >= 1 && profile.cyrillic * 2 >= profile.latin) {
        return Language.RUSSIAN
    }

    if (profile.latin >= 1 && profile.cyrillic == 0 && profile.han == 0) {
        return Language.ENGLISH
    }

    return null
}

private fun isUsableCameraTranslation(
    output: String,
    sourceText: String,
    target: Language,
): Boolean {
    if (output.isBlank()) return false
    if (normalizedCameraText(output) == normalizedCameraText(sourceText)) return false

    val profile = cameraScriptProfile(output)
    if (profile.letters == 0) return false

    return when (target) {
        Language.RUSSIAN ->
            profile.cyrillic >= 2 &&
                profile.cyrillic >= profile.latin &&
                profile.cyrillic * 2 >= profile.han
        Language.ENGLISH ->
            profile.latin >= 2 &&
                profile.latin >= profile.cyrillic * 2 &&
                profile.han == 0
        Language.CHINESE ->
            profile.han >= 1 &&
                profile.han >= max(profile.latin, profile.cyrillic)
    }
}

private fun cleanCameraTranslation(text: String): String = text
    .replace(Regex("\\[\\[LING_\\d+]]"), "")
    .replace(Regex("[ \\t]+"), " ")
    .replace(Regex(" *\\n *"), "\n")
    .trim()

private fun normalizedCameraText(text: String): String = text
    .lowercase()
    .filter(Char::isLetterOrDigit)

@Composable
internal fun CameraTranslationOverlay(
    result: CameraOcrResult,
    translations: List<CameraTranslatedBlock>,
    modifier: Modifier = Modifier,
) {
    if (result.imageWidth <= 0 || result.imageHeight <= 0 || translations.isEmpty()) return

    var opened by remember(translations) { mutableStateOf<CameraTranslatedBlock?>(null) }
    opened?.let { block ->
        AlertDialog(onDismissRequest = { opened = null }, title = { Text("Перевод") },
            text = { Text(block.originalText + "\n\n" + block.translatedText, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { opened = null }) { Text("Закрыть") } })
    }
    BoxWithConstraints(modifier = modifier) {
        val density = LocalDensity.current
        val containerWidthPx = with(density) { maxWidth.toPx() }
        val containerHeightPx = with(density) { maxHeight.toPx() }
        val scale = min(
            containerWidthPx / result.imageWidth.toFloat(),
            containerHeightPx / result.imageHeight.toFloat(),
        )
        val displayedWidth = result.imageWidth * scale
        val displayedHeight = result.imageHeight * scale
        val imageOffsetX = (containerWidthPx - displayedWidth) / 2f
        val imageOffsetY = (containerHeightPx - displayedHeight) / 2f
        val imageRightPx = imageOffsetX + displayedWidth
        val minCardWidthPx = with(density) { 42.dp.toPx() }

        translations.forEach { block ->
            if (
                block.translatedText.isBlank() ||
                block.rect.width() <= 0 ||
                block.rect.height() <= 0
            ) {
                return@forEach
            }

            val leftPx = imageOffsetX + block.rect.left * scale
            val topPx = imageOffsetY + block.rect.top * scale
            val sourceWidthPx = block.rect.width() * scale
            val sourceHeightPx = block.rect.height() * scale
            val availableWidthPx = (imageRightPx - leftPx).coerceAtLeast(1f)
            val desiredWidthPx = max(minCardWidthPx, sourceWidthPx * CARD_WIDTH_EXPANSION)
            val maxWidthPx = min(displayedWidth * CARD_MAX_IMAGE_WIDTH_FRACTION, availableWidthPx)
            val cardWidthPx = min(desiredWidthPx, maxWidthPx).coerceAtLeast(
                min(sourceWidthPx, availableWidthPx),
            )

            val left = with(density) { leftPx.toDp() }
            val top = with(density) { topPx.toDp() }
            val width = with(density) { cardWidthPx.toDp() }
            val sourceHeight = with(density) { sourceHeightPx.toDp() }
            val minHeightValue = sourceHeight.value.coerceIn(MIN_CARD_HEIGHT_DP, MAX_MIN_CARD_HEIGHT_DP)
            val maxHeightValue = max(
                minHeightValue,
                min(sourceHeight.value * CARD_MAX_HEIGHT_FACTOR, CARD_ABSOLUTE_MAX_HEIGHT_DP),
            )
            val minHeight = minHeightValue.dp
            val maxHeight = maxHeightValue.dp
            val fontSp = estimateOverlayFontSp(
                widthDp = width.value,
                sourceHeightDp = sourceHeight.value,
                maxHeightDp = maxHeight.value,
                translatedText = block.translatedText,
            )

            Surface(
                modifier = Modifier
                    .offset(x = left, y = top)
                    .width(width)
                    .clickable { opened = block }
                    .heightIn(min = minHeight, max = maxHeight),
                shape = RoundedCornerShape(5.dp),
                color = Color.White.copy(alpha = 0.94f),
                contentColor = Color(0xFF14202B),
                shadowElevation = 1.dp,
            ) {
                Text(
                    text = block.translatedText,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    fontSize = fontSp.sp,
                    lineHeight = (fontSp * 1.06f).sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = CARD_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun estimateOverlayFontSp(
    widthDp: Float,
    sourceHeightDp: Float,
    maxHeightDp: Float,
    translatedText: String,
): Float {
    val boundedSourceHeight = min(sourceHeightDp, FONT_GEOMETRY_HEIGHT_CAP_DP)
    val geometryLimit = (boundedSourceHeight * 0.58f).coerceIn(MIN_FONT_SP, MAX_FONT_SP)
    val contentLength = translatedText.count { !it.isWhitespace() }.coerceAtLeast(1)

    var size = geometryLimit
    while (size > MIN_FONT_SP) {
        val estimatedCharWidth = size * 0.53f
        val charsPerLine = max(1, (widthDp / estimatedCharWidth).toInt())
        val estimatedLines = ceil(contentLength.toDouble() / charsPerLine.toDouble()).toInt()
            .coerceAtLeast(1)
        if (estimatedLines <= CARD_MAX_LINES && estimatedLines * size * 1.06f <= maxHeightDp) {
            break
        }
        size -= 0.5f
    }
    return size.coerceIn(MIN_FONT_SP, MAX_FONT_SP)
}

private const val CARD_WIDTH_EXPANSION = 1.10f
private const val CARD_MAX_IMAGE_WIDTH_FRACTION = 0.72f
private const val CARD_MAX_HEIGHT_FACTOR = 1.25f
private const val CARD_MAX_LINES = 6
private const val MIN_CARD_HEIGHT_DP = 13f
private const val MAX_MIN_CARD_HEIGHT_DP = 44f
private const val CARD_ABSOLUTE_MAX_HEIGHT_DP = 104f
private const val FONT_GEOMETRY_HEIGHT_CAP_DP = 28f
private const val MIN_FONT_SP = 8.0f
private const val MAX_FONT_SP = 16.0f
