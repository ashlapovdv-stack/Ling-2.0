package com.ling20.translator

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlin.math.roundToInt

private val Active = Color(0xFF087D5B)
private val Accent = Color(0xFF1766CF)

@Composable
internal fun LanguageModelsScreen(
    models: LanguageModels,
    translating: Boolean,
    hint: String?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val inventory = models.inventory
    val tts = rememberOfflineTextToSpeech()
    val canChange = !models.loading && models.work == null && !translating
    var pickerTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var actionsFor by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteFor by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) models.install(uri, pickerTarget)
        pickerTarget = null
    }
    fun pick(target: String?) {
        tts.stop()
        pickerTarget = target
        try {
            picker.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "Не удалось открыть список файлов.", Toast.LENGTH_LONG).show()
        }
    }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, tts) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) tts.refresh()
            if (event == Lifecycle.Event.ON_PAUSE) tts.stop()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(models.success) {
        models.success?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            models.clearNotice()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scroll = rememberScrollState()
        val short = maxHeight < 360.dp
        Column(if (short) Modifier.fillMaxSize().verticalScroll(scroll) else Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
                Text("Языки и модели", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            Column(
                (if (short) Modifier else Modifier.weight(1f).verticalScroll(scroll))
                    .fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hint != null) Text(hint, Modifier.fillMaxWidth()
                    .background(Color(0xFFE6F0FF), RoundedCornerShape(14.dp)).padding(12.dp),
                    color = Color(0xFF16417C), style = MaterialTheme.typography.bodyMedium)
                val model = inventory?.model
                ModelCard {
                    Heading(Icons.Default.Memory, "Языковая модель", if (model != null) {
                        { ActionsButton("Действия с моделью", canChange) { actionsFor = GGUF_ID } }
                    } else null)
                    if (model != null) {
                        Text(model.displayName, style = MaterialTheme.typography.bodyMedium)
                        StatusLine(when {
                            models.loading -> "Загружается…"
                            models.ready -> "Активна"
                            else -> "Не загружена"
                        }, models.ready, formatBytes(model.sizeBytes))
                    } else {
                        Note(if (models.loading) "Проверяю модель…" else "Для текста и диалога без пакетов нужен файл GGUF.")
                        if (!models.loading) StatusLine("Не установлена", false)
                    }
                }
                ModelCard {
                    Heading(Icons.Default.Translate, "Быстрый перевод")
                    Note("Общие пакеты камеры и диалога")
                    inventory?.packs?.forEach { state ->
                        HorizontalDivider(color = Color(0xFFEBEFF5))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(state.pack.title, fontWeight = FontWeight.Medium,
                                    style = MaterialTheme.typography.bodyLarge)
                                val status = when {
                                    state.installed -> "Установлен"
                                    state.present -> "Неполный пакет"
                                    else -> "Не установлен"
                                }
                                StatusLine(status, state.installed,
                                    if (state.present) formatBytes(state.bytes) else null)
                            }
                            if (state.present) ActionsButton("Пакет «${state.pack.title}»", canChange) {
                                actionsFor = state.pack.id
                            }
                        }
                    }
                }
                ModelCard {
                    Heading(Icons.Default.GraphicEq, "Распознавание речи")
                    StatusLine("Встроено", true, inventory?.speechBytes?.takeIf { it > 0 }?.let(::formatBytes))
                }
                VoiceSettings(tts)
                Note("В сумму входят GGUF, пакеты и распознавание речи. Голоса Android и кэш не учитываются.")
                Spacer(Modifier.height(2.dp))
            }
            Surface(color = Color.White, shadowElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Занято моделями", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(inventory?.let { formatBytes(it.totalBytes) } ?: "…", fontWeight = FontWeight.SemiBold)
                    }
                    Button(onClick = { pick(null) }, enabled = canChange,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = RoundedCornerShape(16.dp)) {
                        Icon(Icons.Default.UploadFile, null, Modifier.size(21.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(when {
                            translating -> "Дождитесь перевода"
                            models.loading -> "Подготовка…"
                            else -> "Установить из файла"
                        }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    actionsFor?.let { id ->
        val pack = LanguagePack.entries.find { it.id == id }
        AlertDialog(
            onDismissRequest = { actionsFor = null },
            title = { Text(pack?.let { "Пакет «${it.title}»" } ?: "Языковая модель") },
            text = {
                Column {
                    ActionRow(Icons.Default.SwapHoriz, "Заменить") {
                        actionsFor = null
                        pick(id)
                    }
                    ActionRow(Icons.Default.DeleteOutline, "Удалить", MaterialTheme.colorScheme.error) {
                        actionsFor = null
                        deleteFor = id
                    }
                }
            },
            confirmButton = { TextButton(onClick = { actionsFor = null }) { Text("Закрыть") } },
        )
    }
    deleteFor?.let { id ->
        val pack = LanguagePack.entries.find { it.id == id }
        AlertDialog(
            onDismissRequest = { deleteFor = null },
            title = { Text(pack?.let { "Удалить пакет «${it.title}»?" } ?: "Удалить модель GGUF?") },
            text = { Text(if (pack != null)
                "Пакет перестанет работать в камере и диалоге. Другой пакет и исходный ZIP сохранятся."
                else "Перевод текста станет недоступен. Языковые пакеты и исходный файл сохранятся.") },
            confirmButton = { TextButton(enabled = canChange, onClick = {
                deleteFor = null
                models.remove(pack)
            }) { Text("Удалить", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleteFor = null }) { Text("Отмена") } },
        )
    }
    val replacement = models.replacement
    val work = models.work
    val failure = models.failure
    if (replacement != null) {
        AlertDialog(
            onDismissRequest = { models.respond(false) },
            title = { Text("Заменить модель GGUF?") },
            text = { Text("Новая модель «$replacement» заменит «${inventory?.model?.displayName}» после проверки.",
                Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { models.respond(true) }) { Text("Заменить") } },
            dismissButton = { TextButton(onClick = { models.respond(false) }) { Text("Отмена") } },
        )
    } else if (work != null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(work.title) },
            text = {
                val percent = work.percent
                if (percent == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("$percent %")
                }
            },
            confirmButton = { if (work.cancelable) TextButton(onClick = models::cancel) { Text("Отменить") } },
        )
    } else if (failure != null) {
        AlertDialog(
            onDismissRequest = models::clearNotice,
            title = { Text("Не удалось обновить модели") },
            text = { Text(failure, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = models::clearNotice) { Text("Закрыть") } },
        )
    }
}

@Composable
private fun ModelCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), color = Color.White, shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp), content = content)
    }
}

@Composable
private fun Heading(icon: ImageVector, label: String, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(21.dp), tint = Accent)
        Spacer(Modifier.width(9.dp))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
        action?.invoke()
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun StatusLine(status: String, active: Boolean, size: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val tint = if (active) Active else MaterialTheme.colorScheme.onSurfaceVariant
        Icon(if (active) Icons.Default.CheckCircle else Icons.Default.RemoveCircleOutline, null,
            Modifier.size(15.dp), tint = tint)
        Spacer(Modifier.width(5.dp))
        Text(status, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = tint)
        if (size != null) Text(size, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ActionsButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(Icons.Default.MoreVert, label, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ActionRow(icon: ImageVector, label: String, color: Color = Accent, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = action).padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color)
        Text(label, color = color, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun VoiceSettings(tts: OfflineTextToSpeech) {
    var selecting by rememberSaveable { mutableStateOf<Language?>(null) }
    val choices = tts.choices
    ModelCard {
        Heading(Icons.AutoMirrored.Filled.VolumeUp, "Озвучивание")
        Note("Голоса Android для перевода и диалога")
        if (tts.unavailable) {
            Note("Синтез речи недоступен. Проверьте настройки речи Android.")
        } else if (choices == null) {
            Note("Ищу офлайн-голоса…")
        } else {
            for (language in Language.entries) {
                val options = choices[language].orEmpty()
                val choice = options.selectedVoice(tts.preferred(language))
                val requestId = "preview_" + language.code
                val playing = tts.activeRequestId == requestId
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).heightIn(min = 48.dp)
                        .clickable(enabled = choice != null, role = Role.Button) {
                            tts.stop()
                            selecting = language
                        }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(language.russianName(), fontWeight = FontWeight.Medium)
                            Note(when {
                                choice == null -> "Нет офлайн-голоса"
                                tts.preferred(language) == null -> "Авто · " + voiceLabel(choice, options)
                                else -> voiceLabel(choice, options)
                            })
                        }
                        if (choice != null) Icon(Icons.Default.ExpandMore, "Выбрать голос", tint = Accent)
                    }
                    if (choice != null) IconButton(onClick = {
                        tts.toggleSpeak(requestId, language.sample(), language)
                    }) {
                        Icon(if (playing) Icons.Default.StopCircle else Icons.Default.PlayCircle,
                            (if (playing) "Остановить" else "Прослушать") + " · " + language.russianName(), tint = Accent)
                    }
                }
            }
            if (choices.any { it.value.isEmpty() }) {
                Note("Недостающие голоса можно установить в настройках синтеза речи Android.")
            }
        }
        HorizontalDivider(color = Color(0xFFEBEFF5))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Скорость речи", Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Text(rateLabel(tts.rate), fontWeight = FontWeight.SemiBold, color = Accent)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = tts.rate > MIN_RATE, onClick = { tts.changeRate(tts.rate - 1) }) {
                Icon(Icons.Default.Remove, "Медленнее")
            }
            Slider(value = tts.rate.toFloat(), onValueChange = { tts.changeRate(it.roundToInt()) },
                valueRange = MIN_RATE.toFloat()..MAX_RATE.toFloat(), steps = MAX_RATE - MIN_RATE - 1,
                modifier = Modifier.weight(1f))
            IconButton(enabled = tts.rate < MAX_RATE, onClick = { tts.changeRate(tts.rate + 1) }) {
                Icon(Icons.Default.Add, "Быстрее")
            }
        }
    }

    selecting?.let { language ->
        val options = choices?.get(language).orEmpty()
        AlertDialog(
            onDismissRequest = { selecting = null },
            title = { Text("Голос · " + language.russianName()) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val chosen = tts.preferred(language)
                    fun applyVoice(name: String?) {
                        tts.selectVoice(language, name)
                        selecting = null
                    }
                    VoiceRow("Автоматически", chosen == null) { applyVoice(null) }
                    options.forEach { option ->
                        VoiceRow(voiceLabel(option, options), chosen == option.name) { applyVoice(option.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selecting = null }) { Text("Закрыть") } },
        )
    }
}

private fun voiceLabel(voice: VoiceOption, options: List<VoiceOption>): String {
    val country = voice.locale.getDisplayCountry(java.util.Locale.forLanguageTag("ru"))
    val same = options.filter { it.locale.country == voice.locale.country }
    return if (country.isBlank()) "Голос ${same.indexOf(voice) + 1}"
        else if (same.size == 1) country
        else "$country · Голос ${same.indexOf(voice) + 1}"
}

@Composable
private fun VoiceRow(label: String, selected: Boolean, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.RadioButton, onClick = action).heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null)
        Text(label, color = if (selected) Accent else MaterialTheme.colorScheme.onSurface)
    }
}
