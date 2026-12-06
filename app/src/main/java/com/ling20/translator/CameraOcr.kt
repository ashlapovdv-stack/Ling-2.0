package com.ling20.translator

import ai.onnxruntime.*
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import com.paddle.ocr.model.OCRBox
import com.paddle.ocr.preprocess.*
import com.paddle.ocr.postprocess.*
import com.paddle.ocr.util.BitmapUtils
import com.paddle.ocr.util.OpenCVUtils
import kotlinx.coroutines.*
import org.opencv.core.Mat
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.*

internal data class Reading(val text: String, val confidence: Float, val model: String)
internal data class PhotoRegion(val box: OCRBox, val readings: List<Reading>, val scale: Int,
    val best: Reading = readings.maxBy { it.confidence }) {
    val rect = Rect(floor(box.points.minOf { it.x }).toInt(), floor(box.points.minOf { it.y }).toInt(),
        ceil(box.points.maxOf { it.x }).toInt(), ceil(box.points.maxOf { it.y }).toInt())
}
internal data class CameraOcrResult(val imageWidth: Int, val imageHeight: Int,
    val regions: List<PhotoRegion>, val lines: List<PhotoRegion>, val elapsedMs: Long)

internal fun loadCameraBitmap(context: Context, uriString: String): Bitmap {
    val uri = Uri.parse(uriString)
    val source = if (uri.scheme == "file") ImageDecoder.createSource(File(requireNotNull(uri.path)))
        else ImageDecoder.createSource(context.contentResolver, uri)
    return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val size = info.size
        val scale = min(1.0, 2400.0 / max(size.width, size.height))
        decoder.setTargetSize(max(1, (size.width * scale).roundToInt()), max(1, (size.height * scale).roundToInt()))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
}

private class OfflineModel(context: Context, name: String) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        val bytes = context.assets.open("models/$name.onnx").use { it.readBytes() }
        env.createSession(bytes, options)
    }
    val alphabet by lazy {
        context.assets.open("ocr/$name.txt").bufferedReader(Charsets.UTF_8).use { it.readLines() }
    }
    fun infer(data: FloatArray, shape: LongArray): Pair<FloatArray, LongArray> =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { input ->
            session.run(mapOf(session.inputNames.first() to input)).use { outputs ->
                val tensor = outputs[0] as OnnxTensor
                val buffer = tensor.floatBuffer
                FloatArray(buffer.remaining()).also { buffer.get(it) } to tensor.info.shape
            }
        }
    override fun close() = session.close()
}

internal object CameraOcrEngine {
    suspend fun recognize(context: Context, uriString: String, sourceLanguage: Language?): CameraOcrResult =
        withContext(Dispatchers.Default) {
            val start = android.os.SystemClock.elapsedRealtime()
            check(OpenCVUtils.init(context)) { "Не удалось загрузить OpenCV" }
            val bitmap = loadCameraBitmap(context, uriString)
            val width = bitmap.width
            val height = bitmap.height
            val image = try { BitmapUtils.bitmapToBGRMat(bitmap) } finally { bitmap.recycle() }
            val models = linkedMapOf<String, OfflineModel>()
            try {
                val scripts = when (sourceLanguage) {
                    Language.CHINESE -> listOf("ch")
                    null -> listOf("eslav", "ch")
                    else -> listOf("eslav")
                }
                for (script in scripts) models[script] = OfflineModel(context, "${script}_PP-OCRv5_rec_mobile")
                val regions = mutableListOf<PhotoRegion>()
                OfflineModel(context, "ch_PP-OCRv5_det_mobile").use { detector ->
                    for (scale in listOf(960, 480)) {
                        ensureActive()
                        for (box in detect(image, detector, scale)) {
                            ensureActive()
                            val crop = QuadTextCrop.crop(image, box)
                            try {
                                val input = RecPreprocessor.preprocessBatch(listOf(crop))
                                val readings = models.map { (script, model) ->
                                    val (data, shape) = model.infer(input.tensorData, input.shape)
                                    check(shape.last() == model.alphabet.size.toLong() + 1) { "Словарь OCR несовместим с моделью $script" }
                                    val (text, confidence) = CTCDecoder.decode(data, shape, model.alphabet).single()
                                    Reading(text, confidence, script)
                                }
                                regions += PhotoRegion(box, readings, scale)
                            } finally { crop.release() }
                        }
                    }
                }
                val resolved = resolveScripts(regions)
                val accepted = mutableListOf<PhotoRegion>()
                for (region in resolved.sortedByDescending { it.best.confidence }) {
                    if (region.best.text.isNotBlank() && region.best.confidence >= 0.5f &&
                        accepted.none { sameRegion(region.rect, it.rect) }) accepted += region
                }
                val byBox = accepted.associateBy { it.box }
                val ordered = BoxSorter.sortInReadingOrder(byBox.keys.toList()).map(byBox::getValue)
                CameraOcrResult(width, height, resolved, ordered, android.os.SystemClock.elapsedRealtime() - start)
            } finally {
                models.values.forEach { it.close() }
                image.release()
            }
        }

    // Both alphabets contain Latin and digits. A Latin lookalike returned by the
    // Chinese reader is weak evidence against a Cyrillic reading on a Russian page.
    private fun resolveScripts(regions: List<PhotoRegion>): List<PhotoRegion> {
        val votes = regions.filter { it.scale == 960 }.mapNotNull { region ->
            val reading = region.best
            reading.model.takeIf { reading.confidence >= 0.8f && reading.hasNativeScript() }
        }.groupingBy { it }.eachCount()
        val preferred = votes.keys.singleOrNull() ?: return regions
        return regions.map { region ->
            val local = region.readings.firstOrNull { it.model == preferred }
            if (local != null && local.confidence >= 0.8f &&
                !region.best.hasNativeScript() && region.best.confidence - local.confidence <= 0.1f) {
                region.copy(best = local)
            } else region
        }
    }

    private fun Reading.hasNativeScript() = text.any {
        Character.UnicodeScript.of(it.code) == when (model) {
            "ch" -> Character.UnicodeScript.HAN
            else -> Character.UnicodeScript.CYRILLIC
        }
    }

    private fun detect(image: Mat, detector: OfflineModel, scale: Int): List<OCRBox> {
        val input = DetPreprocessor.preprocess(image, scale, "resize_long", scale, "BGR")
        val (data, shape) = detector.infer(input.tensorData, input.shape)
        return DBPostProcessor.process(data, shape, 0.3f, 0.5f, 1.6f, 1000, true,
            "fast", "quad", image.rows(), image.cols())
    }

    private fun sameRegion(a: Rect, b: Rect): Boolean {
        val intersection = Rect(a)
        if (!intersection.intersect(b)) return false
        val common = intersection.width() * intersection.height()
        val candidateArea = a.width() * a.height()
        val union = a.width() * a.height() + b.width() * b.height() - common
        return common >= 0.55f * union || common >= 0.85f * candidateArea
    }
}
