package com.osiris.ultimate

/**
 * Thin JNI facade for the pinned llama.cpp build.
 *
 * Keep this class and the JNI symbols in llama_jni.cpp in sync. The instance
 * methods intentionally remain public so JNI names are stable and unmangled.
 */
class LlamaBridge {
    external fun loadModelNative(modelPath: String): Boolean
    external fun generateNative(prompt: String): String
    external fun unloadModelNative()

    companion object {
        @Volatile private var libraryLoaded = false

        @Synchronized
        fun loadLibrary() {
            if (libraryLoaded) return
            System.loadLibrary("osiris_jni")
            libraryLoaded = true
        }
    }
}
