package com.ling20.translator

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class InstalledModel(
    val displayName: String,
    val file: File,
    val sizeBytes: Long,
)

internal data class ImportDocument(val name: String, val size: Long?)

class ModelRepository(private val context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val modelDirectory = File(context.filesDir, "models")
    private val destination = File(modelDirectory, "model.gguf")
    private val temp = File(modelDirectory, "importing.gguf")

    fun currentModel(): InstalledModel? {
        val path = preferences.getString(KEY_MODEL_PATH, null) ?: return null
        val file = File(path)
        if (!file.isFile || file.length() == 0L) return null
        return InstalledModel(
            displayName = preferences.getString(KEY_MODEL_NAME, file.name) ?: file.name,
            file = file,
            sizeBytes = file.length(),
        )
    }

    internal fun cleanUp() {
        temp.delete()
    }

    internal fun document(uri: Uri): ImportDocument {
        val name = OpenableColumns.DISPLAY_NAME
        val size = OpenableColumns.SIZE
        return runCatching {
            context.contentResolver.query(uri, arrayOf(name, size), null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val label = cursor.getColumnIndex(name).takeIf { it >= 0 }?.let(cursor::getString)
                val count = cursor.getColumnIndex(size).takeIf { it >= 0 && !cursor.isNull(it) }
                    ?.let(cursor::getLong)?.takeIf { it > 0 }
                ImportDocument(label?.takeIf { it.isNotBlank() } ?: "model.gguf", count)
            }
        }.getOrNull() ?: ImportDocument(uri.lastPathSegment?.substringAfterLast('/') ?: "model.gguf", null)
    }

    // Only the private staging file is writable while copying. Load the new model
    // before replacing the old inode. A mapped model survives the atomic rename.
    internal fun install(
        input: InputStream,
        document: ImportDocument,
        engine: LlamaTranslationEngine,
        checkActive: () -> Unit,
        beforeCommit: () -> Unit,
    ) {
        check(modelDirectory.isDirectory || modelDirectory.mkdirs()) { "Не удалось создать папку для модели." }
        val old = currentModel()
        try {
            val expected = document.size
            if (expected != null) require(expected < modelDirectory.usableSpace) {
                "Недостаточно места. Для установки нужно ещё ${formatBytes(expected - modelDirectory.usableSpace)}."
            }
            temp.outputStream().buffered().use { output ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    checkActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
            require(temp.length() > 1024 * 1024 && (expected == null || temp.length() == expected)) {
                "Файл GGUF неполный. Проверьте размер и повторите установку."
            }
            checkActive()
            beforeCommit()
            try {
                engine.loadModel(InstalledModel(document.name, temp, temp.length()))
                Files.move(temp.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (failure: Throwable) {
                runCatching { if (old != null) engine.loadModel(old) else engine.unloadModel() }
                    .onFailure { failure.addSuppressed(it) }
                throw failure
            }
            preferences.edit()
                .putString(KEY_MODEL_PATH, destination.absolutePath)
                .putString(KEY_MODEL_NAME, document.name)
                .apply()
        } finally {
            temp.delete()
        }
    }

    internal fun removeModel(engine: LlamaTranslationEngine) {
        val old = currentModel() ?: return
        engine.unloadModel()
        if (!old.file.delete() && old.file.exists()) {
            engine.loadModel(old)
            error("Не удалось удалить модель.")
        }
        preferences.edit().remove(KEY_MODEL_PATH).remove(KEY_MODEL_NAME).apply()
    }

    private companion object {
        const val PREFS_NAME = "ling_model_preferences"
        const val KEY_MODEL_PATH = "model_path"
        const val KEY_MODEL_NAME = "model_name"
    }
}
