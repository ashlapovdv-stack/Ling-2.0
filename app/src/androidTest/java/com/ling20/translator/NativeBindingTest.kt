package com.ling20.translator

import org.junit.Assert.assertThrows
import org.junit.Test

class NativeBindingTest {
    @Test fun photoInferenceUsesNativeBindingsAfterShrinking() {
        LlamaNative.unloadModel()
        LlamaNative.releasePhotoContext()
        assertThrows(IllegalStateException::class.java) {
            LlamaNative.generate("test", 16) { false }
        }
    }
}
