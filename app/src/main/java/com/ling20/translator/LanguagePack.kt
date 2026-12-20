package com.ling20.translator

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.File
import java.util.Locale

internal enum class LanguagePack(val id: String, val title: String, val routes: Set<String>) {
    TO_RU("to-RU", "На русский", setOf("zh-en", "en-ru")),
    FROM_RU("from-RU", "С русского", setOf("ru-en", "en-zh"));

    companion object {
        fun forRoute(route: String) = entries.first { route in it.routes }
    }
}

internal data class PackStatus(
    val pack: LanguagePack,
    val installed: Boolean,
    val bytes: Long,
    val present: Boolean,
)

internal data class ModelInventory(
    val model: InstalledModel?,
    val packs: List<PackStatus>,
    val speechBytes: Long,
) {
    val totalBytes get() = (model?.sizeBytes ?: 0L) + packs.sumOf { it.bytes } + speechBytes
    val installedCount get() = packs.count { it.installed }
    fun has(route: String) = packs.any { it.installed && route in it.pack.routes }
}

internal fun formatBytes(bytes: Long): String {
    val mb = bytes / 1_000_000.0
    val russian = Locale.forLanguageTag("ru")
    return when {
        mb >= 1000 -> String.format(russian, "%.2f ГБ", mb / 1000)
        mb >= 1 -> String.format(russian, "%.1f МБ", mb)
        bytes == 0L -> "0 МБ"
        else -> "меньше 1 МБ"
    }
}

internal enum class ModelFormat { GGUF, ZIP }

// A document provider may report application/octet-stream or omit the filename.
// Peek without reopening the document (including non-seekable streams).
internal fun detectFormat(input: InputStream): ModelFormat {
    val invalid = "Выберите модель GGUF или ZIP с языковыми пакетами Ling."
    input.mark(4)
    val magic = try {
        DataInputStream(input).readInt()
    } catch (_: EOFException) {
        throw IllegalArgumentException(invalid)
    } finally {
        input.reset()
    }
    return when (magic) {
        0x47475546 -> ModelFormat.GGUF
        0x504b0304 -> ModelFormat.ZIP
        else -> throw IllegalArgumentException(invalid)
    }
}

// Staging and destination directories share a filesystem. An unfinished change
// is rolled back on the next launch, even for an archive covering both packs.
internal class PackStorage(private val root: File) {
    fun folder(pack: LanguagePack) = File(root, pack.id)
    private val stage = File(root, ".staging")
    private val pending = File(stage, ".pending")
    fun incoming(pack: LanguagePack) = File(stage, pack.id)

    private fun move(from: File, to: File) {
        check(from.renameTo(to)) { "Не удалось обновить пакет. Проверьте свободное место." }
    }

    fun recover() {
        if (pending.isFile) {
            for (pack in LanguagePack.entries) {
                val previous = File(stage, "old-" + pack.id)
                val fresh = File(stage, "new-" + pack.id)
                val target = folder(pack)
                if (previous.exists() || fresh.exists()) {
                    if (target.exists()) move(target, incoming(pack))
                    if (previous.exists()) move(previous, target)
                    if (fresh.exists()) check(fresh.delete())
                }
            }
            check(pending.delete())
        }
        if (stage.exists()) check(stage.deleteRecursively()) { "Не удалось очистить временные файлы." }
    }

    fun replace(extractAndVerify: () -> Set<LanguagePack>): Set<LanguagePack> {
        recover()
        check(stage.mkdirs()) { "Не удалось создать временную папку." }
        try {
            val selected = extractAndVerify()
            check(pending.createNewFile())
            for (pack in selected) {
                val target = folder(pack)
                if (target.exists()) move(target, File(stage, "old-" + pack.id))
                else check(File(stage, "new-" + pack.id).createNewFile())
                move(incoming(pack), target)
            }
            check(pending.delete())
            return selected
        } finally {
            recover()
        }
    }

    fun remove(pack: LanguagePack) {
        recover()
        val target = folder(pack)
        if (target.exists()) {
            move(target, stage)
            recover()
        }
    }
}
