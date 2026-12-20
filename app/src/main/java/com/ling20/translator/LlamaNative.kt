package com.ling20.translator

import java.util.function.BooleanSupplier

internal object LlamaNative {
    init {
        System.loadLibrary("ling_llama")
    }

    fun loadModel(path: String) = nativeLoadModel(path)

    fun unloadModel() = nativeUnloadModel()

    fun generate(prompt: String, maxTokens: Int, stopRequested: BooleanSupplier? = null): String =
        nativeGenerate(prompt, maxTokens, stopRequested)

    external fun releasePhotoContext()

    private external fun nativeLoadModel(modelPath: String)
    private external fun nativeUnloadModel()
    private external fun nativeGenerate(prompt: String, maxTokens: Int, stopRequested: BooleanSupplier?): String
}
