package com.ling20.translator

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
internal fun PhotoInspector(result: CameraOcrResult, uri: String, modifier: Modifier) {
    var hits by remember(result) { mutableStateOf(emptyList<PhotoRegion>()) }
    var index by remember(hits) { mutableIntStateOf(0) }
    Canvas(modifier.pointerInput(result) {
        detectTapGestures { tap ->
            val s = min(size.width.toFloat() / result.imageWidth, size.height.toFloat() / result.imageHeight)
            val x = ((tap.x - (size.width - result.imageWidth * s) / 2) / s).toInt()
            val y = ((tap.y - (size.height - result.imageHeight * s) / 2) / s).toInt()
            hits = result.regions.filter { it.rect.contains(x, y) }.sortedBy { it.rect.width() * it.rect.height() }
        }
    }) {
        val s = min(size.width / result.imageWidth, size.height / result.imageHeight)
        val origin = Offset((size.width - result.imageWidth * s) / 2, (size.height - result.imageHeight * s) / 2)
        for (region in result.regions) {
            val points = region.box.points.map { origin + Offset(it.x * s, it.y * s) }
            points.indices.forEach { i ->
                drawLine(if (region in result.lines) Color.Cyan else Color.Yellow, points[i], points[(i + 1) % 4], 1.dp.toPx())
            }
        }
    }
    val region = hits.getOrNull(index) ?: return
    val context = LocalContext.current
    val preview by produceState<Bitmap?>(null, region, uri) {
        value = withContext(Dispatchers.IO) {
            val image = loadCameraBitmap(context, uri)
            try {
                val mat = com.paddle.ocr.util.BitmapUtils.bitmapToBGRMat(image)
                try {
                    val crop = com.paddle.ocr.postprocess.QuadTextCrop.crop(mat, region.box)
                    try { com.paddle.ocr.util.BitmapUtils.bgrMatToBitmap(crop) } finally { crop.release() }
                } finally { mat.release() }
            } finally { image.recycle() }
        }
    }
    AlertDialog(onDismissRequest = { hits = emptyList() },
        title = { Text("Область ${index + 1} из ${hits.size}") },
        text = { Column {
            preview?.let { Image(it.asImageBitmap(), "Фрагмент OCR", Modifier.fillMaxWidth().height(82.dp)) }
            region.readings.forEach { Text("${it.model} · ${(100 * it.confidence).roundToInt()}% · ${it.text.ifBlank { "Пусто" }}") }
            Text(when {
                region in result.lines -> "Включена в результат"
                region.best.text.isBlank() -> "Пустой результат"
                region.best.confidence < 0.5f -> "Уверенность ниже 50%"
                else -> "Совпадает с более уверенной областью"
            })
        } },
        dismissButton = { if (hits.size > 1) TextButton(onClick = { index = (index + 1) % hits.size }) { Text("Следующая") } },
        confirmButton = { TextButton(onClick = { hits = emptyList() }) { Text("Закрыть") } })
}
