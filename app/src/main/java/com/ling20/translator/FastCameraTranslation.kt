package com.ling20.translator

import android.content.Context
import android.net.Uri
import io.github.marcosholgado.translatekit.ModelSpec
import io.github.marcosholgado.translatekit.TranslateKit
import io.github.marcosholgado.translatekit.TranslationModel
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

internal class CameraPacks(private val context: Context) {
    private val root = File(context.noBackupFilesDir, "camera-packs-v1")
    private val manifest by lazy {
        JSONObject(context.assets.open("camera-packs.json").bufferedReader().use { it.readText() })
    }
    private val packs = mapOf("to-RU" to setOf("zh-en", "en-ru"), "from-RU" to setOf("ru-en", "en-zh"))

    fun missing(pair: String): Boolean = !directory(pair).isDirectory

    private fun directory(pair: String): File {
        val pack = packs.entries.first { pair in it.value }.key
        return File(root, "$pack/$pair")
    }

    fun install(uri: Uri, checkActive: () -> Unit = {}) {
        val stage = File(root, "import-" + UUID.randomUUID())
        check(stage.mkdirs()) { "Не удалось создать папку для пакета" }
        try {
            val seen = mutableSetOf<String>()
            val stream = checkNotNull(context.contentResolver.openInputStream(uri)) { "Файл недоступен" }
            ZipInputStream(stream.buffered()).use { zip ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    require(manifest.has(name) && seen.add(name)) { "Выберите ZIP с языковыми пакетами Ling" }
                    val spec = manifest.getJSONObject(name)
                    val size = spec.getLong("size")
                    val digest = MessageDigest.getInstance("SHA-256")
                    var bytes = 0L
                    val pack = packs.entries.first { name.substringBefore('/') in it.value }.key
                    val file = File(stage, "$pack/$name")
                    file.parentFile!!.mkdirs()
                    file.outputStream().buffered().use { output ->
                        while (true) {
                            checkActive()
                            val count = zip.read(buffer)
                            if (count < 0) break
                            bytes += count
                            require(bytes <= size) { "Неверный размер файла модели" }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                        }
                    }
                    val hash = digest.digest().joinToString("") { "%02x".format(it) }
                    require(bytes == size && hash == spec.getString("sha256")) { "Файл модели повреждён" }
                }
            }
            val names = manifest.keys().asSequence().toSet()
            val expected = packs.filterKeys { File(stage, it).isDirectory }
            val directions = expected.values.flatten().toSet()
            require(expected.isNotEmpty() && seen == names.filter { it.substringBefore('/') in directions }.toSet()) {
                "Языковой пакет неполный"
            }
            checkActive()
            synchronized(CameraPacks::class.java) {
                for (pack in expected.keys) {
                    val dest = File(root, pack)
                    check(dest.isDirectory || File(stage, pack).renameTo(dest)) { "Не удалось установить пакет" }
                }
            }
        } finally {
            if (stage.exists()) stage.deleteRecursively()
        }
    }

    fun load(pair: String): TranslationModel {
        val directory = directory(pair)
        check(directory.isDirectory) { "Требуется пакет Ling-camera-${directory.parentFile!!.name}.zip" }
        val files = manifest.keys().asSequence().filter { it.startsWith("$pair/") }.associate {
            manifest.getJSONObject(it).getString("role") to File(directory, it.substringAfter('/')).absolutePath
        }
        val vocab = files["vocab"]?.let { listOf(it) }
            ?: listOf(files.getValue("srcVocab"), files.getValue("trgVocab"))
        TranslateKit.init(context)
        check(TranslateKit.isInitialized()) { "Движок перевода недоступен на этом устройстве" }
        return TranslateKit.loadModel(ModelSpec(pair.substringBefore('-'), pair.substringAfter('-'),
            files.getValue("model"), vocab, files.getValue("lexicalShortlist")))
    }
}

internal fun cameraRoute(source: Language, target: Language): List<String> = when {
    source == target -> emptyList()
    source == Language.ENGLISH || target == Language.ENGLISH -> listOf("${source.code}-${target.code}")
    else -> listOf("${source.code}-en", "en-${target.code}")
}

// Each photograph or conversation owns its handles. Language pairs are loaded once, on first use.
internal class FastCameraTranslation(private val packs: CameraPacks) : TranslationEngine, AutoCloseable {
    private val models = mutableMapOf<String, TranslationModel>()
    override val isReady = true
    override val loadedModelName = "Bergamot"
    override fun translate(text: String, source: Language, target: Language): String =
        cameraRoute(source, target).fold(text) { input, pair ->
            models.getOrPut(pair) { packs.load(pair) }.translate(input, false).text
        }

    override fun close() {
        models.values.forEach { it.close() }
        models.clear()
    }
}
