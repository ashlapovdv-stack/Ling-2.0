package com.ling20.translator

import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.IconButton
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private enum class CameraSourceLanguage(
    val language: Language?,
    val title: String,
    val symbol: String,
) {
    AUTO(null, "Авто", "🌐"),
    RUSSIAN(Language.RUSSIAN, Language.RUSSIAN.displayName, "🇷🇺"),
    ENGLISH(Language.ENGLISH, Language.ENGLISH.displayName, "🇬🇧"),
    CHINESE(Language.CHINESE, Language.CHINESE.displayName, "🇨🇳");

    companion object {
        fun from(language: Language?): CameraSourceLanguage = when (language) {
            Language.RUSSIAN -> RUSSIAN
            Language.ENGLISH -> ENGLISH
            Language.CHINESE -> CHINESE
            null -> AUTO
        }
    }
}

private val CameraOverlay = Color(0xC91B2736)
private val CameraOverlayStrong = Color(0xE01B2736)

@Composable
internal fun CameraModeScreen(
    selectedImageUri: String?,
    onImageSelected: (String?) -> Unit,
    defaultSource: Language?,
    defaultTarget: Language,
    engine: LlamaTranslationEngine,
    modelReady: Boolean,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var sourceName by rememberSaveable(defaultSource, defaultTarget) {
        mutableStateOf(
            if (defaultSource == defaultTarget) CameraSourceLanguage.AUTO.name
            else CameraSourceLanguage.from(defaultSource).name,
        )
    }
    var targetName by rememberSaveable(defaultTarget) { mutableStateOf(defaultTarget.name) }
    val viewing = selectedImageUri != null
    BackHandler(enabled = viewing) { onImageSelected(null) }
    val window = LocalActivity.current?.window
    if (viewing && window != null) DisposableEffect(window) {
        val view = window.decorView
        val controller = WindowCompat.getInsetsController(window, view)
        val previousBehavior = controller.systemBarsBehavior
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = previousBehavior
        }
    }
    var diagnostics by rememberSaveable(selectedImageUri) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var showLanguages by rememberSaveable(selectedImageUri) { mutableStateOf(false) }
    var fitWhole by rememberSaveable(selectedImageUri) { mutableStateOf(false) }
    var cameraError by rememberSaveable { mutableStateOf<String?>(null) }
    var torchEnabled by rememberSaveable { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var hasCameraPermission by remember {
        mutableStateOf(
            context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var ocrResult by remember { mutableStateOf<CameraOcrResult?>(null) }
    var layer by rememberSaveable(selectedImageUri) { mutableStateOf("Перевод") }
    var ocrRunning by remember { mutableStateOf(false) }
    var ocrError by rememberSaveable { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(PhotoTranslation(emptyList(), 0, 0)) }
    var translationJob by remember { mutableStateOf<Job?>(null) }
    var translationMs by remember { mutableStateOf<Long?>(null) }
    var translationRunning by remember { mutableStateOf(false) }
    var translationError by rememberSaveable { mutableStateOf<String?>(null) }

    val source = CameraSourceLanguage.valueOf(sourceName)
    val target = Language.valueOf(targetName)

    val packs = remember { CameraPacks(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var packVersion by remember { mutableStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }
    val needed = remember(ocrResult, source, target, packVersion) {
        val sources = ocrResult?.let { result -> cameraCandidates(result, source.language, target).map { it.source } }
            ?: source.language?.let { listOf(it) } ?: Language.entries
        sources.flatMap { cameraRoute(it, target) }.distinct().filter(packs::missing)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            importing = true
            importError = null
            try {
                withContext(Dispatchers.IO) { packs.install(uri) }
                packVersion++
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                importError = e.localizedMessage
            } finally {
                importing = false
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        cameraError = if (granted) null else "Для съёмки нужно разрешить доступ к камере."
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            onImageSelected(uri.toString())
            cameraError = null
        }
    }

    LaunchedEffect(Unit) {
        if (!viewing && !hasCameraPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    LaunchedEffect(selectedImageUri, source.language) {
        val uri = selectedImageUri
        if (uri == null) {
            ocrResult = null
            ocrRunning = false
            ocrError = null
        } else {
            ocrResult = null
            ocrRunning = true
            ocrError = null
            runCatching {
                CameraOcrEngine.recognize(
                    context = context.applicationContext,
                    uriString = uri,
                    sourceLanguage = source.language,
                )
            }.onSuccess { result ->
                ocrResult = result
                if (result.regions.isEmpty()) {
                    ocrError = "Строки и слова не найдены. Попробуйте приблизить текст или улучшить освещение."
                }
            }.onFailure { error ->
                ocrError = "Ошибка OCR: ${error.message ?: "неизвестная ошибка"}"
            }
            ocrRunning = false
        }
    }

    LaunchedEffect(ocrResult, source.language, target, packVersion) {
        val result = ocrResult
        progress = PhotoTranslation(emptyList(), 0, 0)
        translationError = null
        translationMs = null

        if (result == null || result.lines.isEmpty()) {
            translationRunning = false
            return@LaunchedEffect
        }
        if (needed.isNotEmpty()) {
            translationRunning = false
            return@LaunchedEffect
        }

        val started = SystemClock.elapsedRealtime()
        translationJob = coroutineContext.job
        translationRunning = true
        val fast = FastCameraTranslation(packs)
        runCatching {
            try {
                translateCameraOcrBlocks(
                    engine = fast,
                    result = result,
                    explicitSource = source.language,
                    target = target,
                    onProgress = { progress = it },
                )
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Default) {
                    fast.close()
                }
            }
        }.onSuccess {
            translationMs = SystemClock.elapsedRealtime() - started
        }.onFailure { error ->
            coroutineContext.ensureActive()
            translationError = "Перевод прерван. Обработано ${progress.processed} из ${progress.total}. ${error.message.orEmpty()}"
        }
        translationRunning = false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        when {
            selectedImageUri != null -> {
                ZoomablePhoto(selectedImageUri, fitWhole) {
                    ocrResult?.let { result ->
                        if (layer == "Перевод" && progress.blocks.isNotEmpty()) {
                            CameraTranslationOverlay(result, progress.blocks, Modifier.fillMaxSize(), engine.takeIf { modelReady && it.isReady }, target)
                        } else if (layer == "Рамки") {
                            PhotoInspector(result, selectedImageUri, Modifier.fillMaxSize())
                        }
                    }
                }
                Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().displayCutoutPadding().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Surface(shape = CircleShape, color = CameraOverlayStrong) {
                        IconButton(onClick = { onImageSelected(null) }) {
                            Icon(Icons.Default.Close, "Вернуться к камере", tint = Color.White)
                        }
                    }
                    Surface(shape = RoundedCornerShape(24.dp), color = CameraOverlayStrong) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.TextButton(onClick = {
                                layer = if (layer == "Перевод") "Фото" else "Перевод"
                            }) { Text(if (layer == "Перевод") "Оригинал" else "Перевод", color = Color.White) }
                            Box {
                                IconButton(onClick = { menu = true }) {
                                    Icon(Icons.Default.MoreVert, "Параметры просмотра", tint = Color.White)
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text(if (fitWhole) "Заполнить экран" else "Показать целиком") },
                                        onClick = { fitWhole = !fitWhole; menu = false })
                                    DropdownMenuItem(text = { Text("Языки перевода") },
                                        onClick = { showLanguages = !showLanguages; menu = false })
                                    DropdownMenuItem(text = { Text(if (diagnostics) "Скрыть диагностику" else "Диагностика OCR") },
                                        onClick = {
                                            diagnostics = !diagnostics
                                            layer = if (diagnostics) "Рамки" else "Перевод"
                                            menu = false
                                        })
                                }
                            }
                        }
                    }
                }
                Column(Modifier.align(Alignment.BottomCenter).displayCutoutPadding().padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    if (ocrRunning || ocrError != null || diagnostics) CameraOcrStatus(ocrRunning, ocrResult, ocrError)
                    val status = when {
                        translationError != null -> translationError
                        translationRunning -> "Перевожу… ${progress.processed} из ${progress.total}"
                        diagnostics && translationMs != null -> "Переведено ${progress.blocks.size} из ${progress.total} · " +
                            String.format(java.util.Locale.getDefault(), "%.1f с", translationMs!! / 1000.0)
                        layer == "Перевод" && translationMs != null && progress.missed > 0 ->
                            "Без перевода: ${progress.missed} из ${progress.total}"
                        else -> null
                    }
                    if (status != null) Surface(shape = RoundedCornerShape(16.dp), color = CameraOverlayStrong) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(status, color = Color.White, style = MaterialTheme.typography.labelMedium)
                            if (translationRunning) androidx.compose.material3.TextButton(onClick = {
                                translationJob?.cancel()
                                translationRunning = false
                                translationError = "Остановлено. Обработано ${progress.processed} из ${progress.total}"
                            }) { Text("Стоп", color = Color.White) }
                        }
                    }
                }
            }

            hasCameraPermission -> {
                LiveCameraPreview(
                    lifecycleOwner = lifecycleOwner,
                    onCaptureReady = { imageCapture = it },
                    onCameraReady = { camera ->
                        boundCamera = camera
                        if (camera == null) torchEnabled = false
                    },
                    onError = {
                        imageCapture = null
                        boundCamera = null
                        torchEnabled = false
                        cameraError = it
                    },
                )
            }

            else -> {
                CameraPermissionState(
                    onRequestPermission = {
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    },
                )
            }
        }

        if (selectedImageUri == null) Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(132.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.58f), Color.Transparent),
                    ),
                ),
        )

        if (!viewing || showLanguages) CameraLanguageRow(
            source = source,
            target = target,
            onSourceSelected = { selected ->
                sourceName = selected.name
                if (selected.language == target) {
                    targetName = Language.entries.first { it != selected.language }.name
                }
            },
            onTargetSelected = { selected ->
                targetName = selected.name
                if (source.language == selected) {
                    sourceName = CameraSourceLanguage.AUTO.name
                }
            },
            onSwap = {
                val explicitSource = source.language
                if (explicitSource != null && explicitSource != target) {
                    sourceName = CameraSourceLanguage.from(target).name
                    targetName = explicitSource.name
                }
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .displayCutoutPadding().padding(start = 16.dp, end = 16.dp, top = if (viewing) 64.dp else 14.dp),
        )

        if (needed.isNotEmpty() && layer == "Перевод") {
            val packName = if (needed.first() in listOf("zh-en", "en-ru")) "to-RU" else "from-RU"
            Column(Modifier.align(Alignment.TopCenter).padding(top = if (viewing && showLanguages) 124.dp else 72.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Button(enabled = !importing, onClick = { picker.launch(arrayOf("*/*")) }) {
                    Text(if (importing) "Устанавливаю пакет…" else "Выбрать Ling-camera-$packName.zip")
                }
                importError?.let { Text(it, color = Color.White, modifier = Modifier.background(CameraOverlayStrong)) }
            }
        }

        if (cameraError != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 78.dp, start = 18.dp, end = 18.dp),
                shape = RoundedCornerShape(14.dp),
                color = Color(0xD9B42318),
                contentColor = Color.White,
            ) {
                Text(
                    cameraError!!,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        if (selectedImageUri == null) Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(170.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.68f)),
                    ),
                ),
        )

        if (!viewing) CameraControls(
            hasCameraPermission = hasCameraPermission,
            captureReady = imageCapture != null,
            onGallery = { galleryLauncher.launch("image/*") },
            onCapture = {
                captureCameraPhoto(
                        context = context,
                        imageCapture = imageCapture,
                        onImageSelected = { uri ->
                            onImageSelected(uri?.toString())
                            cameraError = null
                        },
                        onError = { cameraError = it },
                    )
            },
            torchEnabled = torchEnabled,
            torchAvailable = selectedImageUri == null &&
                hasCameraPermission &&
                boundCamera?.cameraInfo?.hasFlashUnit() == true,
            onToggleTorch = {
                val camera = boundCamera
                if (camera != null && camera.cameraInfo.hasFlashUnit()) {
                    val next = !torchEnabled
                    camera.cameraControl.enableTorch(next)
                    torchEnabled = next
                    cameraError = null
                }
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 24.dp, vertical = 18.dp),
        )
    }
}

@Composable
private fun CameraOcrStatus(
    running: Boolean,
    result: CameraOcrResult?,
    error: String?,
    modifier: Modifier = Modifier,
) {
    val message = when {
        running -> "Распознаю текст…"
        error != null -> error
        result != null -> "OCR: ${result.lines.size} строк · ${result.elapsedMs} мс"
        else -> return
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = if (error != null) Color(0xD9B42318) else CameraOverlayStrong,
        contentColor = Color.White,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            if (running) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = Color.White,
                )
            }
            Text(message, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CameraPermissionState(onRequestPermission: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Default.CameraAlt,
            contentDescription = null,
            modifier = Modifier.size(52.dp),
            tint = Color.White,
        )
        Spacer(Modifier.height(14.dp))
        Text(
            "Нужен доступ к камере",
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = onRequestPermission) {
            Text("Разрешить")
        }
    }
}

@Composable
private fun CameraControls(
    hasCameraPermission: Boolean,
    captureReady: Boolean,
    torchEnabled: Boolean,
    torchAvailable: Boolean,
    onGallery: () -> Unit,
    onCapture: () -> Unit,
    onToggleTorch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        CameraOverlayAction(
            icon = Icons.Default.PhotoLibrary,
            label = "Галерея",
            contentDescription = "Выбрать изображение из галереи",
            onClick = onGallery,
        )

        Surface(
            modifier = Modifier
                .size(82.dp)
                .clickable(
                    enabled = hasCameraPermission && captureReady,
                    onClick = onCapture,
                ),
            shape = CircleShape,
            color = Color.Transparent,
            border = BorderStroke(
                4.dp,
                if (hasCameraPermission && captureReady) {
                    Color.White
                } else {
                    Color.White.copy(alpha = 0.38f)
                },
            ),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Surface(
                    modifier = Modifier.size(64.dp),
                    shape = CircleShape,
                    color = if (hasCameraPermission && captureReady) {
                        Color.White
                    } else {
                        Color.White.copy(alpha = 0.42f)
                    },
                ) {}
            }
        }

        CameraOverlayAction(
            icon = if (torchEnabled) Icons.Default.FlashOff else Icons.Default.FlashOn,
            label = "Фонарик",
            contentDescription = if (torchEnabled) "Выключить фонарик" else "Включить фонарик",
            enabled = torchAvailable,
            active = torchEnabled,
            onClick = onToggleTorch,
        )
    }
}

@Composable
private fun CameraOverlayAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    contentDescription: String,
    enabled: Boolean = true,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Surface(
            modifier = Modifier
                .size(54.dp)
                .clickable(enabled = enabled, onClick = onClick),
            shape = CircleShape,
            color = when {
                !enabled -> CameraOverlay.copy(alpha = 0.45f)
                active -> MaterialTheme.colorScheme.primary.copy(alpha = 0.92f)
                else -> CameraOverlay
            },
            contentColor = Color.White,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    icon,
                    contentDescription = contentDescription,
                    modifier = Modifier.size(27.dp),
                )
            }
        }
        Text(
            label,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun LiveCameraPreview(
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    onCaptureReady: (ImageCapture?) -> Unit,
    onCameraReady: (Camera?) -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    DisposableEffect(lifecycleOwner, previewView) {
        onCaptureReady(null)
        onCameraReady(null)
        val future = ProcessCameraProvider.getInstance(context)
        val listener = Runnable {
            runCatching {
                val cameraProvider = future.get()
                val selector = CameraSelector.DEFAULT_BACK_CAMERA
                check(cameraProvider.hasCamera(selector)) {
                    "Задняя камера недоступна на этом устройстве."
                }

                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()

                cameraProvider.unbindAll()
                val camera = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    selector,
                    preview,
                    capture,
                )
                onCaptureReady(capture)
                onCameraReady(camera)
            }.onFailure { throwable ->
                onCaptureReady(null)
                onCameraReady(null)
                onError(throwable.message ?: "Не удалось открыть камеру.")
            }
        }
        future.addListener(listener, context.mainExecutor)

        onDispose {
            onCaptureReady(null)
            onCameraReady(null)
            if (future.isDone) {
                runCatching { future.get().unbindAll() }
            }
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxSize(),
    )
}

private fun captureCameraPhoto(
    context: Context,
    imageCapture: ImageCapture?,
    onImageSelected: (Uri?) -> Unit,
    onError: (String) -> Unit,
) {
    val capture = imageCapture ?: return
    val directory = File(context.cacheDir, "camera").apply { mkdirs() }
    val photo = File(directory, "ling-${System.currentTimeMillis()}.jpg")
    val options = ImageCapture.OutputFileOptions.Builder(photo).build()

    capture.takePicture(
        options,
        context.mainExecutor,
        object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                onImageSelected(Uri.fromFile(photo))
            }

            override fun onError(exception: ImageCaptureException) {
                onError(exception.message ?: "Не удалось сохранить снимок.")
            }
        },
    )
}

@Composable
private fun ZoomablePhoto(uri: String, fitWhole: Boolean, overlays: @Composable () -> Unit) {
    val context = LocalContext.current
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { runCatching { loadCameraBitmap(context, uri).asImageBitmap() }.getOrNull() }
    }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val image = bitmap ?: return@BoxWithConstraints
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        if (width <= 0f || height <= 0f) return@BoxWithConstraints
        val fit = minOf(width / image.width, height / image.height)
        val fillZoom = maxOf(width / image.width, height / image.height) / fit
        var zoom by remember(uri, width, height, fitWhole) { mutableStateOf(if (fitWhole) 1f else fillZoom) }
        var shift by remember(uri, width, height, fitWhole) { mutableStateOf(Offset.Zero) }
        Box(Modifier.fillMaxSize().pointerInput(uri, width, height, fitWhole) {
            detectTransformGestures { center, pan, factor, _ ->
                val next = (zoom * factor).coerceIn(1f, maxOf(6f, fillZoom * 2f))
                val ratio = next / zoom
                val moved = shift * ratio + (center - Offset(width / 2, height / 2)) * (1f - ratio) + pan
                val maxX = ((image.width * fit * next - width) / 2).coerceAtLeast(0f)
                val maxY = ((image.height * fit * next - height) / 2).coerceAtLeast(0f)
                shift = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
                zoom = next
            }
        }) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                translationX = shift.x
                translationY = shift.y
            }) {
                Image(image, "Выбранное изображение", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                overlays()
            }
        }
    }
}

@Composable
private fun CameraLanguageRow(
    source: CameraSourceLanguage,
    target: Language,
    onSourceSelected: (CameraSourceLanguage) -> Unit,
    onTargetSelected: (Language) -> Unit,
    onSwap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CameraSourcePicker(
            source = source,
            onSelected = onSourceSelected,
            modifier = Modifier.weight(1f),
        )

        Surface(
            modifier = Modifier
                .size(42.dp)
                .clickable(enabled = source.language != null, onClick = onSwap),
            shape = CircleShape,
            color = CameraOverlayStrong,
            contentColor = if (source.language != null) Color.White else Color.White.copy(alpha = 0.42f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.SwapHoriz,
                    contentDescription = "Поменять языки",
                    modifier = Modifier.size(23.dp),
                )
            }
        }

        CameraTargetPicker(
            language = target,
            onSelected = onTargetSelected,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun CameraSourcePicker(
    source: CameraSourceLanguage,
    onSelected: (CameraSourceLanguage) -> Unit,
    modifier: Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        CameraLanguageSurface(
            symbol = source.symbol,
            title = source.title,
            onClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            CameraSourceLanguage.entries.forEach { item ->
                DropdownMenuItem(
                    text = {
                        Text(
                            if (item == CameraSourceLanguage.AUTO) {
                                "${item.symbol}  Автоопределение"
                            } else {
                                "${item.symbol}  ${item.title}"
                            },
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelected(item)
                    },
                )
            }
        }
    }
}

@Composable
private fun CameraTargetPicker(
    language: Language,
    onSelected: (Language) -> Unit,
    modifier: Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        CameraLanguageSurface(
            symbol = language.cameraFlag(),
            title = language.displayName,
            onClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Language.entries.forEach { item ->
                DropdownMenuItem(
                    text = { Text("${item.cameraFlag()}  ${item.displayName}") },
                    onClick = {
                        expanded = false
                        onSelected(item)
                    },
                )
            }
        }
    }
}

@Composable
private fun CameraLanguageSurface(
    symbol: String,
    title: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = CameraOverlayStrong,
        contentColor = Color.White,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(symbol, style = MaterialTheme.typography.titleMedium)
            Text(
                title,
                modifier = Modifier
                    .padding(start = 7.dp)
                    .weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Icon(
                Icons.Default.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = Color.White.copy(alpha = 0.72f),
            )
        }
    }
}

private fun Language.cameraFlag(): String = when (this) {
    Language.RUSSIAN -> "🇷🇺"
    Language.ENGLISH -> "🇬🇧"
    Language.CHINESE -> "🇨🇳"
}
