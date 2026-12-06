---
name: ling-offline-ocr
description: Diagnose and improve Ling offline Android image OCR, multilingual recognition, text geometry, translated overlays and performance without image-specific workarounds.
---

# Ling offline OCR

Use this when changing image recognition, line/word grouping, language selection, camera preprocessing or translation overlays.

## Workflow

1. Establish the actual baseline: current version, OCR engines and model revisions, preprocessing, input size, result geometry, hardware and timings. Reproduce the reported problem on the original image when authorized, and on unrelated fixtures with reference text. Do not train or tune against the evaluation set.
2. Compare OCR output before translation. Keep source text, region polygon/rectangle, reading order, engine provenance and comparable confidence separate. Retain ambiguous candidates until geometry and text evidence can resolve them. Do not replace a complete line with a partial reconstruction or assign a word to several unrelated lines.
3. Evaluate each stage independently: text region detection, orientation/rectification, recognition, grouping, translation, overlay. Never use hand-coded output for test photos, brand names or individual strings. Preserve serial numbers, technical identifiers, units and punctuation.
4. For mixed Russian, English and Simplified Chinese, compare appropriate offline models against real images. A candidate is PP-OCRv5 mobile with language-specific recognition via ONNX Runtime, subject to measured accuracy, resource footprint and supported Android versions. Do not replace the current engine until a standalone comparison justifies the change.
5. Use a diverse, separated evaluation set: clear and blurry labels, oblique and curved text, mixed scripts, Chinese single characters, industrial plates, tables, dense text, small print, numeric IDs, varied lighting. Record character error rate, missed/extra regions, exact identifier match, region overlap and reading order; for overlays check layout and fully accessible translated text.
6. Measure processing time per stage, peak memory, cancellation and responsiveness on an Android device. Reuse model instances safely, bound image decoding, apply expensive preprocessing only when needed, and avoid running inference on the UI thread.
7. Add regression tests with synthetic fixtures and authorized independent photos (do not commit confidential photos without permission). Validate actual camera/gallery entry points and offline behavior. Report what was measured, what improved, and what was not verified. No hard-coded expected outputs in production, hidden fallbacks or temporary patches.

References:
- [Android CameraX](https://developer.android.com/media/camera/camerax)
- [Android memory management](https://developer.android.com/topic/performance/memory)
- [ML Kit text recognition on Android](https://developers.google.com/ml-kit/vision/text-recognition/v2/android)
- [PaddleOCR Android deployment](https://www.paddleocr.ai/latest/en/version3.x/inference_deployment/cross_platform/android_deployment.html)
- [ONNX Runtime mobile](https://onnxruntime.ai/docs/tutorials/mobile/)
