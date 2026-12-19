package com.ling20.translator

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

@Composable
internal fun DialogScreen(book: DialogBook, engine: TranslationEngine, modelReady: Boolean, loading: Boolean) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val tts = rememberOfflineTextToSpeech()
    val session = remember { DialogSession(context.applicationContext, scope, book, engine, tts) }
    val languages = book.languages
    val busy = session.busy
    val needsPacks = session.missing.isNotEmpty() && !modelReady
    var pending by remember { mutableStateOf<Language?>(null) }
    var showPacks by remember { mutableStateOf(false) }
    var showClear by remember { mutableStateOf(false) }
    var showInput by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<DialogLine?>(null) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) session.install(it)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) session.begin(pending)
        else if (!granted) session.notice = "Разрешите микрофон в настройках приложения или введите фразу с клавиатуры."
        pending = null
    }

    fun listen(language: Language?) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            session.begin(language)
        } else {
            pending = language
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Leaving the tab, locking the screen or switching apps always requires an explicit restart.
    DisposableEffect(owner, session) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && session.phase != DialogPhase.IMPORTING) session.stop()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            session.stop()
        }
    }
    DisposableEffect(busy, view) {
        val previous = view.keepScreenOn
        if (busy) view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    BackHandler(enabled = busy) { session.stop() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 420.dp
        val compactLanguages = maxWidth < 368.dp
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = if (compact) 2.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 10.dp),
        ) {
            if (!compact || !busy) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Диалог", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold)
                IconButton(enabled = !busy, onClick = { showPacks = true }) {
                    Icon(Icons.Default.FolderOpen, "Языковые пакеты")
                }
                IconButton(onClick = {
                    book.sound = !book.sound
                    if (!book.sound && session.phase == DialogPhase.SPEAKING) tts.stop()
                }) {
                    Icon(if (book.sound) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                        if (book.sound) "Выключить озвучивание" else "Включить озвучивание",
                        tint = if (book.sound) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(enabled = !busy && (book.lines.isNotEmpty() || book.draft != null),
                    onClick = { showClear = true }) {
                    Icon(Icons.Default.DeleteOutline, "Очистить диалог")
                }
            }
            if (!compact || !busy) Row(verticalAlignment = Alignment.CenterVertically) {
                LanguagePicker(languages.first, !busy, { book.languages = languages.choose(true, it) }, Modifier.weight(1f), compact = compactLanguages)
                IconButton(enabled = !busy, onClick = { book.languages = languages.swap() }) {
                    Icon(Icons.Default.SwapHoriz, "Поменять языки местами")
                }
                LanguagePicker(languages.second, !busy, { book.languages = languages.choose(false, it) }, Modifier.weight(1f), compact = compactLanguages)
            }

            val listState = rememberLazyListState()
            val newest = book.lines.lastOrNull()
            LaunchedEffect(book.lines.size, newest, session.current) {
                if (book.lines.isNotEmpty() || session.current != null) {
                    listState.scrollToItem(if (session.current == null) book.lines.lastIndex else book.lines.size)
                }
            }
            if (book.lines.isEmpty() && session.current == null) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
                    if (!compact) {
                        Box(Modifier.size(88.dp).background(Color(0xFFE2EEFF), CircleShape),
                            contentAlignment = Alignment.Center) {
                            Icon(if (needsPacks) Icons.Default.FolderOpen else Icons.Default.GraphicEq, null,
                                Modifier.size(46.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Text(if (needsPacks) "Нужны языковые пакеты" else "Говорите по очереди",
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center)
                    Text(
                        if (needsPacks) "Выберите Ling-dialog.zip без распаковки. Он содержит оба направления перевода."
                        else "Ling определит язык и переведёт фразу после паузы. Дождитесь «Слушаю» перед следующей репликой.",
                        Modifier.padding(horizontal = 12.dp), textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!needsPacks && session.missing.isNotEmpty() && !busy) {
                        TextButton(onClick = { showPacks = true }) { Text("Ускорить перевод · Установить пакеты") }
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState,
                    verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(book.lines) { line ->
                        DialogBubble(line, !busy, onPlay = session::replay, onEdit = {
                            editing = line
                            showInput = true
                        })
                    }
                    session.current?.let { input ->
                        item { Text(input.text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyLarge) }
                    }
                }
            }

            session.notice?.let {
                Text(it, Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            if (busy) {
                val live = session.phase == DialogPhase.LISTENING || session.phase == DialogPhase.RECORDING
                Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (live) Box(Modifier.size(10.dp).background(Color(0xFF009E74), CircleShape))
                    else CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(session.phase.title, fontWeight = FontWeight.SemiBold)
                }
            }
            if (!busy && !needsPacks) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    for (lang in listOf(languages.first, languages.second)) {
                        OutlinedButton(onClick = { listen(lang) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp)) {
                            Icon(Icons.Default.Mic, "Записать одну фразу", Modifier.size(19.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(lang.displayName, maxLines = 1)
                        }
                        if (lang == languages.first) IconButton(onClick = { editing = null; showInput = true }) {
                            Icon(if (book.draft == null) Icons.Default.Keyboard else Icons.Default.Edit,
                                if (book.draft == null) "Ввести фразу" else "Исправить фразу")
                        }
                    }
                }
            }
            Button(
                onClick = {
                    when {
                        busy -> session.stop()
                        needsPacks -> importer.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                        else -> listen(null)
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = if (compact) 48.dp else 56.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (busy) Color(0xFF183D70) else MaterialTheme.colorScheme.primary),
            ) {
                Icon(when {
                    busy -> Icons.Default.Stop
                    needsPacks -> Icons.Default.FolderOpen
                    else -> Icons.Default.GraphicEq
                }, null)
                Spacer(Modifier.width(8.dp))
                Text(when {
                    session.phase == DialogPhase.IMPORTING -> "Отменить"
                    busy -> "Остановить"
                    needsPacks && loading -> "Выбрать ZIP с языками"
                    needsPacks -> "Установить языки из ZIP"
                    book.lines.isEmpty() -> "Начать диалог"
                    else -> "Продолжить диалог"
                }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (showClear) AlertDialog(
        onDismissRequest = { showClear = false },
        title = { Text("Очистить диалог?") },
        text = { Text("Все реплики этого разговора будут удалены.") },
        confirmButton = { TextButton(onClick = {
            book.lines.clear()
            book.draft = null
            session.notice = null
            showClear = false
        }) { Text("Очистить") } },
        dismissButton = { TextButton(onClick = { showClear = false }) { Text("Отмена") } },
    )
    if (showPacks) AlertDialog(
        onDismissRequest = { showPacks = false },
        title = { Text("Языковые пакеты") },
        text = {
            Text(if (session.missing.isEmpty()) "Быстрый перевод подключён для всех трёх языков. Камера и диалог используют одни и те же пакеты."
                else "Для быстрого перевода выберите файл Ling-dialog.zip. Пакеты камеры тоже подходят.\n\nНе хватает пакетов для перевода ${session.missing.joinToString(" и ")}."
                    + if (modelReady) "\n\nПока используется локальная модель GGUF. Перевод может занять больше времени." else "")
        },
        confirmButton = {
            if (session.missing.isNotEmpty()) TextButton(onClick = {
                showPacks = false
                importer.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            }) { Text("Выбрать ZIP") }
        },
        dismissButton = { TextButton(onClick = { showPacks = false }) { Text("Закрыть") } },
    )
    if (showInput) {
        val original = editing
        val draft = original?.speech ?: book.draft
        var language by remember { mutableStateOf(draft?.language?.takeIf {
            original != null || it == languages.first || it == languages.second
        } ?: languages.first) }
        var text by remember { mutableStateOf(draft?.text.orEmpty()) }
        AlertDialog(
            onDismissRequest = { showInput = false },
            title = { Text(if (original == null) "Ввести фразу" else "Исправить фразу") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (original == null) TextButton(onClick = { language = languages.other(language) }) {
                        Icon(Icons.Default.SwapHoriz, "Сменить направление")
                        Spacer(Modifier.width(6.dp))
                        Text("${language.displayName} → ${languages.other(language).displayName}")
                    }
                    OutlinedTextField(text, { if (it.length <= 1000) text = it }, label = { Text(language.displayName) },
                        minLines = 2, maxLines = 5, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = {
                showInput = false
                session.begin(typed = SpokenLine(language, text.trim()), replacing = original)
            }) { Text("Перевести") } },
            dismissButton = { TextButton(onClick = { showInput = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun DialogBubble(line: DialogLine, enabled: Boolean, onPlay: (SpokenLine) -> Unit, onEdit: () -> Unit) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (line.left) Arrangement.Start else Arrangement.End) {
        Surface(Modifier.fillMaxWidth(0.94f),
            shape = RoundedCornerShape(18.dp, 18.dp, if (line.left) 18.dp else 4.dp, if (line.left) 4.dp else 18.dp),
            color = if (line.left) Color.White else Color(0xFFE1EDFF),
        ) {
            Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 4.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${line.speech.language.code.uppercase()} → ${line.target.code.uppercase()}",
                        modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold,
                        color = Color(0xFF2365B3), style = MaterialTheme.typography.labelLarge)
                    IconButton(enabled = enabled, onClick = onEdit) {
                        Icon(Icons.Default.Edit, "Исправить реплику", Modifier.size(19.dp))
                    }
                    IconButton(onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Перевод", line.translation))
                        if (android.os.Build.VERSION.SDK_INT < 33)
                            Toast.makeText(context, "Перевод скопирован", Toast.LENGTH_SHORT).show()
                    }) { Icon(Icons.Default.ContentCopy, "Скопировать перевод", Modifier.size(19.dp)) }
                    IconButton(enabled = enabled, onClick = { onPlay(SpokenLine(line.target, line.translation)) }) {
                        Icon(Icons.Default.VolumeUp, "Повторить перевод", tint = MaterialTheme.colorScheme.primary)
                    }
                }
                SelectionContainer {
                    Column(Modifier.padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(line.speech.text, color = Color(0xFF556579), style = MaterialTheme.typography.bodyMedium)
                        Text(line.translation, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
