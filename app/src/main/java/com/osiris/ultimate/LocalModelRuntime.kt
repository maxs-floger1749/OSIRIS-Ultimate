package com.osiris.ultimate

/**
 * Stable app-facing boundary for local language models.
 * The current adapter delegates to the existing llama.cpp JNI ABI, so both
 * Qwen and a llama-compatible OSIRIS Neural GGUF use the same runtime safely.
 */
internal interface LocalModelRuntime {
    fun load(path: String): Boolean
    fun generate(prompt: String): String
    fun unload()
}

internal class LlamaCppModelRuntime(
    private val loadNative: (String) -> Boolean,
    private val generateNative: (String) -> String,
    private val unloadNative: () -> Unit
) : LocalModelRuntime {
    override fun load(path: String): Boolean = loadNative(path)
    override fun generate(prompt: String): String = generateNative(prompt)
    override fun unload() = unloadNative()
}
