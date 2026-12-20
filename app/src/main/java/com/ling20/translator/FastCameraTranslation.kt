package com.ling20.translator

import android.content.Context
import android.net.Uri
import io.github.marcosholgado.translatekit.ModelSpec
import io.github.marcosholgado.translatekit.TranslateKit
import io.github.marcosholgado.translatekit.TranslationModel
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.io.InputStream
import java.util.zip.ZipInputStream

internal class CameraPacks(private val context: Context) {
    private val root = File(context.noBackupFilesDir, "camera-packs-v1")
    private val manifest by lazy {
        JSONObject(context.assets.open("camera-packs.json").bufferedReader().use { it.readText() })
    }
    private val storage = PackStorage(root)
    private val filesByPack by lazy {
        manifest.keys().asSequence().groupBy { LanguagePack.forRoute(it.substringBefore('/')) }
    }

    fun recover() = synchronized(writeLock) { storage.recover() }
    fun remove(pack: LanguagePack) = synchronized(writeLock) { storage.remove(pack) }

    private fun complete(pack: LanguagePack): Boolean = filesByPack.getValue(pack).all { name ->
        val file = File(storage.folder(pack), name)
        file.isFile && file.length() == manifest.getJSONObject(name).getLong("size")
    }

    fun inventory() = LanguagePack.entries.map { pack ->
        val dir = storage.folder(pack)
        PackStatus(pack, complete(pack), dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }, dir.exists())
    }

    fun missing(pair: String): Boolean = !complete(LanguagePack.forRoute(pair))
    private fun directory(pair: String) = File(storage.folder(LanguagePack.forRoute(pair)), pair)

    fun install(uri: Uri, checkActive: () -> Unit = {}) {
        checkNotNull(context.contentResolver.openInputStream(uri)) { "Файл недоступен" }.use { input ->
            install(input, checkActive = checkActive)
        }
    }

    fun install(
        input: InputStream,
        required: LanguagePack? = null,
        checkActive: () -> Unit = {},
        beforeCommit: () -> Unit = {},
    ): Set<LanguagePack> = synchronized(writeLock) {
        storage.replace {
            val seen = mutableSetOf<String>()
            ZipInputStream(input.buffered()).use { zip ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    require(manifest.has(name) && seen.add(name)) { "Выберите ZIP с языковыми пакетами Ling" }
                    val spec = manifest.getJSONObject(name)
                    val size = spec.getLong("size")
                    val digest = MessageDigest.getInstance("SHA-256")
                    var bytes = 0L
                    val pack = LanguagePack.forRoute(name.substringBefore('/'))
                    val file = File(storage.incoming(pack), name)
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
            val selected = LanguagePack.entries.filter { storage.incoming(it).isDirectory }.toSet()
            require(selected.isNotEmpty() && seen == selected.flatMap { filesByPack.getValue(it) }.toSet()) {
                "Языковой пакет неполный. Проверьте ZIP."
            }
            require(required == null || required in selected) {
                "В этом ZIP нет пакета «${required?.title}»."
            }
            checkActive()
            beforeCommit()
            selected
        }
    }

    private companion object { val writeLock = Any() }

    fun load(pair: String): TranslationModel {
        val directory = directory(pair)
        check(!missing(pair)) { "Установите пакет «${LanguagePack.forRoute(pair).title}» в разделе «Языки и модели»." }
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
