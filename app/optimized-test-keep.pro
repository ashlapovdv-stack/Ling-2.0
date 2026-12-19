-keep class androidx.tracing.Trace { *; }
# The instrumentation APK shares Kotlin with the optimized target. AndroidJUnitRunner
# uses the public stdlib facades (notably LazyKt) before any app test is loaded.
-keep class kotlin.Lazy** { *; }
-keep class kotlin.InitializedLazyImpl { *; }
-keep class kotlin.SynchronizedLazyImpl { *; }
-keep class kotlin.jvm.internal.Intrinsics { *; }
-keep class kotlin.jvm.internal.Lambda { *; }
-keep interface kotlin.jvm.functions.** { *; }
