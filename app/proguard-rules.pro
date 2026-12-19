# llama.cpp resolves these entry points by their JNI names.
-keep class com.ling20.translator.LlamaNative { native <methods>; }

# ONNX Runtime accesses its Java classes and members through JNI.
-keep class ai.onnxruntime.** { *; }
-keep class io.github.marcosholgado.translatekit.** { *; }
-keep class com.ling20.translator.SpeechNative { native <methods>; }
