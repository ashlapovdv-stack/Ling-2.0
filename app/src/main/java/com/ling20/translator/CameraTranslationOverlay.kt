package com.ling20.translator

import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.max
import kotlin.math.min

data class CameraTranslatedBlock(
    val rect: Rect,
    val originalText: String,
    val translatedText: String,
    val source: Language,
)

internal data class CameraTranslationCandidate(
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

internal data class PhotoTranslation(
    val blocks: List<CameraTranslatedBlock>,
    val processed: Int,
    val total: Int,
) {
    val missed get() = processed - blocks.size
}

// Complete scalar values stay legible at their original coordinates. A label that
// also includes a measurement still goes to the translator as a complete line.
private val measurement = Regex(
    """[+−-]?\d+(?:[.,]\d+)?\s*(?:mg|kg|g|µg|μg|mcg|mL|L|kJ|J|kcal|cal|mm|cm|km|m|mV|V|mA|A|kW|W|Hz|°[CF]|кг|мг|г|мл|кДж|ккал)""",
    RegexOption.IGNORE_CASE,
)

internal fun cameraCandidates(result: CameraOcrResult, explicitSource: Language?, target: Language): List<CameraTranslationCandidate> =
    result.lines.mapNotNull { line ->
        val clean = line.best.text.trim()
        val source = explicitSource ?: detectCameraBlockLanguage(cameraScriptProfile(clean))
        if (source == null || source == target || clean.none(Char::isLetter) || measurement.matches(clean)) null
        else CameraTranslationCandidate(line.rect, clean, source)
    }

internal suspend fun translateCameraOcrBlocks(
    engine: TranslationEngine,
    result: CameraOcrResult,
    explicitSource: Language?,
    target: Language,
    onProgress: (PhotoTranslation) -> Unit,
) {
    check(engine.isReady) { "Локальная модель не загружена" }
    val candidates = cameraCandidates(result, explicitSource, target)
    val blocks = mutableListOf<CameraTranslatedBlock>()
    onProgress(PhotoTranslation(emptyList(), 0, candidates.size))
    candidates.forEachIndexed { index, line ->
        val output = withContext(Dispatchers.Default) {
            val context = currentCoroutineContext()
            val started = System.nanoTime()
            fun timedOut() = System.nanoTime() - started >= 60_000_000_000L
            try {
                val raw = engine.translatePhotoLine(line.text, line.source, target) {
                    !context.isActive || timedOut()
                }
                context.ensureActive()
                cleanCameraTranslation(raw)
            } catch (error: RuntimeException) {
                context.ensureActive()
                if (timedOut()) throw IllegalStateException("Модель не завершила строку за 60 с", error)
                if (error !is IllegalArgumentException) throw error
                ""
            }
        }
        if (isUsableCameraTranslation(output, line.text, target)) {
            blocks += CameraTranslatedBlock(line.rect, line.text, output, line.source)
        }
        onProgress(PhotoTranslation(blocks.toList(), index + 1, candidates.size))
    }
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
    refinement: LlamaTranslationEngine? = null,
    target: Language = Language.RUSSIAN,
) {
    if (result.imageWidth <= 0 || result.imageHeight <= 0 || translations.isEmpty()) return

    var opened by remember(result, target) { mutableStateOf<CameraTranslatedBlock?>(null) }
    opened?.let { block ->
        var refining by remember(block) { mutableStateOf(false) }
        var detail by remember(block) { mutableStateOf(block.translatedText) }
        var error by remember(block) { mutableStateOf<String?>(null) }
        LaunchedEffect(block, refining) {
            if (!refining || refinement == null) return@LaunchedEffect
            try {
                detail = withContext(Dispatchers.Default) {
                    val job = currentCoroutineContext()
                    try {
                        refinement.translatePhotoLine(block.originalText, block.source, target) { !job.isActive }
                            .also { check(it.isNotBlank()) { "Модель вернула пустой ответ" } }
                    } finally {
                        LlamaNative.releasePhotoContext()
                    }
                }
                error = null
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                error = e.localizedMessage
            } finally {
                refining = false
            }
        }
        AlertDialog(onDismissRequest = { opened = null }, title = { Text("Перевод") },
            text = { Text(block.originalText + "\n\n" + detail + error?.let { "\n\n$it" }.orEmpty(), Modifier.verticalScroll(rememberScrollState())) },
            dismissButton = { if (refinement != null) TextButton(enabled = !refining, onClick = { refining = true }) { Text(if (refining) "Уточняю…" else "Уточнить") } },
            confirmButton = { TextButton(onClick = { opened = null }) { Text("Закрыть") } })
    }
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val scale = min(width.toFloat() / result.imageWidth, height.toFloat() / result.imageHeight)
        val dx = (width - result.imageWidth * scale) / 2
        val dy = (height - result.imageHeight * scale) / 2
        val slots = remember(result) {
            val rects = result.lines.map { it.rect }
            rects.associateWith { photoLabelSlot(it, rects, result.imageWidth, result.imageHeight) }
        }
        translations.forEach { block ->
            val rect = slots[block.rect] ?: return@forEach
            if (rect.isEmpty || scale <= 0f) return@forEach
            val layout = remember(rect, scale, density, block.translatedText) {
                fitPhotoLabel(block.translatedText, (rect.width() * scale).toInt().coerceAtLeast(1),
                    (rect.height() * scale).toInt().coerceAtLeast(1), with(density) { 14.dp.toPx() })
            }
            val x = (dx + rect.left * scale).roundToInt()
            val y = (dy + rect.top * scale + (rect.height() * scale - layout.height) / 2).roundToInt()
            Canvas(Modifier.offset { IntOffset(x, y) }
                .size(with(density) { layout.width.toDp() }, with(density) { layout.height.toDp() })
                .semantics { contentDescription = block.translatedText }
                .clickable { opened = block }) {
                drawRect(Color.White.copy(alpha = 0.96f))
                layout.draw(drawContext.canvas.nativeCanvas)
            }
        }
    }
}
