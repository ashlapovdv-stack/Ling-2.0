# The separately optimized AndroidJUnitRunner/test APK resolves these target
# entry points and Kotlin facades at runtime. Keep their ABI in this variant.
-keep,allowoptimization class androidx.tracing.Trace { *; }
-keep,allowoptimization class androidx.concurrent.futures.** { *; }
-keep,allowoptimization class kotlin.Lazy** { *; }
-keep,allowoptimization class kotlin.Result** { *; }
-keep,allowoptimization class kotlin.TuplesKt** { *; }
-keep,allowoptimization class kotlin.collections.** { public protected *; }
-keep,allowoptimization class kotlin.ranges.** { public protected *; }
-keep,allowoptimization class kotlin.io.CloseableKt { *; }
-keep,allowoptimization class kotlin.jdk7.AutoCloseableKt { *; }
-keep,allowoptimization class kotlin.jvm.** { public protected *; }
-keep,allowoptimization class kotlin.time.** { public protected *; }
-keep,allowoptimization class kotlin.coroutines.** { public protected *; }
-keep,allowoptimization class kotlinx.coroutines.** { public protected *; }

-keep,allowoptimization class com.ling20.translator.Language { *; }
-keep,allowoptimization class com.ling20.translator.CameraOcr* { *; }
-keep,allowoptimization class com.ling20.translator.CameraTranslationOverlayKt { *; }
-keep,allowoptimization class com.ling20.translator.Photo* { *; }
-keep,allowoptimization class com.ling20.translator.Reading { *; }
-keep,allowoptimization class com.ling20.translator.CameraPacks { *; }
-keep,allowoptimization class com.ling20.translator.FastCameraTranslation { *; }
-keep,allowoptimization class com.ling20.translator.DialogSpeech { *; }
-keep,allowoptimization class com.ling20.translator.SpokenLine { *; }
-keep,allowoptimization class com.ling20.translator.LlamaNative { *; }
-keep,allowoptimization class com.ling20.translator.TranslationEngine** { *; }
-keep,allowoptimization class com.paddle.ocr.model.OCRBox { *; }
