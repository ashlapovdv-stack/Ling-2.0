package com.ling20.translator

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile

internal data class ModelWork(val title: String, val cancelable: Boolean = false, val percent: Int? = null)
internal const val GGUF_ID = "gguf"

// Activity-scoped so rotation cannot resubmit a document or reload the engine mid-import.
internal class LanguageModels(app: Application) : AndroidViewModel(app) {
    val engine = LlamaTranslationEngine()
    private val repository = ModelRepository(app)
    private val storage = CameraPacks(app)
    private val canceled = AtomicBoolean()
    private val speechBytes by lazy {
        ZipFile(app.applicationInfo.sourceDir).use { apk ->
            speechAssets.sumOf { apk.getEntry("assets/models/$it")?.size?.coerceAtLeast(0L) ?: 0L }
        }
    }

    var inventory by mutableStateOf<ModelInventory?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var ready by mutableStateOf(false)
        private set
    var work by mutableStateOf<ModelWork?>(null)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var success by mutableStateOf<String?>(null)
        private set
    var replacement by mutableStateOf<String?>(null)
        private set
    private var decision: CompletableDeferred<Boolean>? = null

    init {
        viewModelScope.launch {
            runCatching {
                inventory = withContext(Dispatchers.IO) {
                    repository.cleanUp()
                    storage.recover()
                    inspect()
                }
                inventory?.model?.let { model ->
                    withContext(Dispatchers.IO) { engine.loadModel(model) }
                }
            }.onFailure { failure = it.message ?: "Не удалось открыть языковые модели." }
            ready = engine.isReady
            loading = false
        }
    }

    private fun inspect() = ModelInventory(repository.currentModel(), storage.inventory(), speechBytes)

    fun clearNotice() {
        failure = null
        success = null
    }

    fun respond(replace: Boolean) { decision?.complete(replace) }
    fun cancel() { if (work?.cancelable == true) canceled.set(true) }

    private suspend fun confirm(name: String): Boolean = withContext(Dispatchers.Main.immediate) {
        val deferred = CompletableDeferred<Boolean>()
        decision = deferred
        replacement = name
        try {
            deferred.await()
        } finally {
            decision = null
            replacement = null
        }
    }

    private fun runWork(initial: ModelWork, action: suspend () -> String?) {
        if (loading || work != null) return
        clearNotice()
        canceled.set(false)
        work = initial
        viewModelScope.launch {
            try {
                success = withContext(Dispatchers.IO) { action() }
            } catch (_: ImportCanceled) {
                success = "Установка отменена"
            } catch (_: SecurityException) {
                failure = "Нет доступа к файлу. Выберите его заново."
            } catch (_: java.util.zip.ZipException) {
                failure = "Архив повреждён. Выберите ZIP с языковыми пакетами Ling."
            } catch (_: IOException) {
                failure = "Не удалось прочитать или сохранить файл. Проверьте файл и свободное место."
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                failure = e.message ?: "Не удалось обновить модели."
            } finally {
                runCatching { withContext(Dispatchers.IO) { inspect() } }
                    .onSuccess { inventory = it }
                    .onFailure { failure = "Не удалось проверить сохранённые файлы." }
                ready = engine.isReady
                work = null
            }
        }
    }

    fun remove(pack: LanguagePack?) = runWork(ModelWork("Удаляю…")) {
        if (pack != null) {
            storage.remove(pack)
            "Пакет «${pack.title}» удалён"
        } else {
            repository.removeModel(engine)
            "Языковая модель удалена"
        }
    }

    fun install(uri: Uri, target: String?) = runWork(ModelWork("Проверяю файл…", true)) {
        val job = currentCoroutineContext()
        fun checkActive() {
            job.ensureActive()
            if (canceled.get()) throw ImportCanceled()
        }
        val document = repository.document(uri)
        val resolver = getApplication<Application>().contentResolver
        val stream = checkNotNull(resolver.openInputStream(uri)) { "Не удалось открыть файл." }
        var progress = -1
        ProgressInput(stream) { bytes ->
            checkActive()
            document.size?.let { size ->
                val percent = (100.0 * bytes / size).toInt().coerceIn(0, 100)
                if (progress != percent) {
                    progress = percent
                    work = ModelWork("Читаю файл…", true, percent)
                }
            }
        }.buffered(128 * 1024).use { input ->
            when (detectFormat(input)) {
                ModelFormat.GGUF -> {
                    require(target == null || target == GGUF_ID) { "Для замены пакета нужен ZIP." }
                    if (inventory?.model != null && !confirm(document.name)) throw ImportCanceled()
                    repository.install(input, document, engine, ::checkActive) {
                        work = ModelWork("Загружаю модель…")
                    }
                    "Языковая модель загружена"
                }
                ModelFormat.ZIP -> {
                    require(target != GGUF_ID) { "Для замены языковой модели выберите GGUF." }
                    val required = target?.let { id -> LanguagePack.entries.first { it.id == id } }
                    val changed = storage.install(input, required, ::checkActive) {
                        work = ModelWork("Сохраняю пакеты…")
                    }
                    if (changed.size == 2) "Оба пакета установлены" else "Пакет «${changed.first().title}» установлен"
                }
            }
        }
    }
}

private class ImportCanceled : Exception()

private class ProgressInput(input: InputStream, private val report: (Long) -> Unit) : FilterInputStream(input) {
    private var bytes = 0L
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = super.read(buffer, offset, length)
        if (count > 0) {
            bytes += count
            report(bytes)
        }
        return count
    }
}
