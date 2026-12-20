# Ling 2.0

Offline neural translator for Android.

## Product scope

Ling 2.0 is an Android-only translator designed to work locally on the device.

Supported languages:

- Russian
- English
- Simplified Chinese

Translation directions:

- Russian ↔ English
- Russian ↔ Chinese
- English ↔ Chinese

## Main modes

The app has four bottom navigation tiles:

1. **Перевод** — text translation
2. **Камера** — live camera / gallery capture with offline OCR and staged image translation
3. **Диалог** — two-way offline spoken conversation with automatic language selection
4. **Настройки** — translation and camera defaults, local model, app information and **Настройки → История**

History is intentionally not a separate bottom navigation item.

## Current status

Implemented and CI-build verified:

- Kotlin + Jetpack Compose + Material 3 UI
- Russian / English / Chinese language selection
- automatic source-language detection for text translation
- source/target language swap
- text input up to 5000 characters
- offline on-device speech input where supported by Android
- offline Android TTS voices only
- local translation history (up to 200 successful translations)
- Settings → History with clear-history action
- Settings → Translation with default input/output languages
- Settings → Camera with independent default input/output languages
- Settings → Languages and models
- Android Storage Access Framework picker for `.gguf` models
- GGUF header validation and copy into app-private storage
- llama.cpp pinned as a Git submodule
- Android NDK/CMake JNI bridge
- CPU-only on-device model loading and token generation
- TranslateGemma-specific translation prompt support
- `LlamaTranslationEngine` connected to the Translate button
- inference runs off the UI thread
- no server/API translation fallback
- no Android `INTERNET` permission
- Camera stage 1: full-screen CameraX preview, runtime camera permission, photo capture, gallery image selection, rear-camera torch control and language flags
- Camera and gallery photo OCR with bundled PP-OCRv5 mobile models (ONNX Runtime). Detection runs at two scales. The inspection layer shows regions, rectified crops, recognition candidates and their disposition. Translation uses the installed offline text model.

## Языки и модели

Откройте **Настройки → Языки и модели → Установить из файла**. Ling определяет
GGUF и ZIP по содержимому. Один архив Ling-dialog.zip содержит оба направления.
Можно выбрать по очереди Ling-camera-to-RU.zip и Ling-camera-from-RU.zip.
Уже установленные пакеты автоматически доступны и камере, и диалогу.
В меню рядом с каждым установленным пакетом или моделью можно выбрать
замену или удаление. Удаляется только копия в Ling.

Размеры показаны для установленных файлов модели GGUF, распакованных пакетов
и встроенных моделей распознавания речи. Голоса Android и кэш в сумму не входят.
В «Озвучивании» выберите офлайн-голос отдельно для каждого языка, прослушайте
пример или измените скорость от 0,5× до 2,0×. Параметры общие у перевода и диалога.

## Диалог

По умолчанию выбраны русский и английский. Оба языка можно менять, включая
китайский. Установка общих пакетов описана выше. Если для направления нет
пакета, Ling использует загруженную
модель GGUF, которая может работать медленнее.

Нажмите **Начать диалог** и разрешите доступ к микрофону. Говорите по очереди,
дожидаясь надписи «Слушаю». Пауза около 0,7 с завершает реплику. Длина реплики
до 25 с. Можно говорить на любом из двух языков без строгого чередования.
Пока Ling переводит и озвучивает ответ, микрофон закрыт. В ручном режиме кнопки
с названиями языков записывают по одной фразе. Доступны ввод с клавиатуры,
исправление отдельной реплики, повторное озвучивание, выделение и копирование.
Для речи нужны установленные офлайн-голоса Android. Если голоса нет, будет
доступен текст. При сворачивании или переключении вкладок запись останавливается.
Последние 100 реплик хранятся в памяти открытого приложения отдельно от истории.
Аудио на диск не записывается.

Распознавание выполняют Whisper tiny Q5_1 и Silero VAD 6.2 через закреплённый
whisper.cpp и общий с llama.cpp CPU-бэкенд ggml. При сборке Gradle запускает
tools/prepare_speech.py и проверяет SHA-256 весов. Файл со всеми направлениями
перевода создаётся командой `python3 tools/pack_camera_models.py dialog Ling-dialog.zip`.
Проверка логики выполняется командой `gradle :app:testOptimizedUnitTest`.
Для проверки на эмуляторе используются тестовые данные, см. tools/test_optimized.sh.

## Local model

The optional GGUF translation model is not committed to Git and is not bundled into the APK.

1. copy a compatible `.gguf` model to the Android device;
2. open **Настройки → Языки и модели**;
3. tap **Установить из файла**;
4. select the file;
5. Ling copies it into app-private storage and loads it through llama.cpp.

Current recommended translation model: **TranslateGemma 4B GGUF Q4_K_M**. Qwen GGUF models remain supported as alternatives.

The native build is CPU-only and `arm64-v8a`. GPU acceleration can be evaluated after the baseline translator is stable.

## Architecture

```text
Compose UI
  ↓
Ling app state
  ↓
TranslationEngine
  ↓
LlamaTranslationEngine
  ↓
LlamaNative (JNI)
  ↓
llama.cpp (Android NDK / CMake)
  ↓
GGUF model in app-private storage

Camera image
  ↓
PP-OCRv5 mobile (offline)
  ↓
recognized text lines + grouped bounding rectangles
  ↓
translated overlay

Settings
  ├─ Translation defaults
  ├─ Camera defaults
  ├─ Languages and models
  └─ History
       ↓
     local SharedPreferences storage
```

## Native dependency

`llama.cpp` is pinned as a Git submodule under `third_party/llama.cpp`.

Clone with submodules:

```bash
git clone --recurse-submodules <repo-url>
```

For an existing clone:

```bash
git submodule update --init --recursive
```

## Build

The project builds for `arm64-v8a` using Java 17, stable Android API 36, Android NDK and CMake. GitHub Actions runs a debug APK build on pushes to `main`, checks out the llama.cpp submodule recursively, and bundles checksum-verified PP-OCRv5 mobile models for fully offline camera recognition.

## Privacy / offline principle

The Android manifest does not request Internet access. Translation, model loading, history, speech input/TTS and OCR are designed to work locally on the device.
Local builds require Python 3. Gradle runs `tools/prepare_ocr.py` to download approximately 29 MB of ONNX weights at build time. Upstream Android geometry and preprocessing are attributed in `third_party/paddle-ocr/NOTICE`.

### Быстрый перевод камеры

Перед сборкой выполните `bash tools/prepare_bergamot.sh`. Для камеры используется
Mozilla Bergamot через translate-kit v0.1.0. Пакеты устанавливаются в «Настройки → Языки и модели». Для перевода с английского и китайского на русский нужен
Ling-camera-to-RU.zip. Обратные направления добавляет Ling-camera-from-RU.zip.
Для китайского и русского используется промежуточный английский. После установки
интернет не требуется. Нажатие на подпись открывает исходник и перевод, а кнопка
«Уточнить» использует выбранную пользователем GGUF-модель для этой строки.

Сборка пакета: `python tools/pack_camera_models.py to-RU Ling-camera-to-RU.zip`
(для обратного пакета замените to-RU на from-RU). Источники и SHA-256 закреплены
в app/src/main/assets/camera-packs.json.
