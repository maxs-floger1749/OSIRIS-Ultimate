package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelRuntimeTest {
    @Test
    fun llamaAdapterDelegatesLoadGenerateAndUnload() {
        var loadedPath = ""
        var unloaded = false
        val runtime = LlamaCppModelRuntime(
            loadNative = { path -> loadedPath = path; true },
            generateNative = { prompt -> "reply:$prompt" },
            unloadNative = { unloaded = true }
        )

        assertTrue(runtime.load("/models/osiris_neural.gguf"))
        assertEquals("/models/osiris_neural.gguf", loadedPath)
        assertEquals("reply:hello", runtime.generate("hello"))
        runtime.unload()
        assertTrue(unloaded)
    }

    @Test
    fun modelCatalogRecognizesFirstPartyAndKeepsLegacyFallback() {
        assertEquals(
            LocalModelId.OSIRIS_NEURAL,
            ModelCatalog.fromSourceName("OSIRIS-Neural-v0-q4.gguf").id
        )
        assertEquals(
            LocalModelId.QWEN_FALLBACK,
            ModelCatalog.fromSourceName("qwen2.5.gguf").id
        )
        assertFalse(ModelCatalog.osirisNeural.fileName == ModelCatalog.qwenFallback.fileName)
        assertTrue(ModelCatalog.osirisNeural.minimumFileSizeBytes < ModelCatalog.qwenFallback.minimumFileSizeBytes)
        assertEquals(1_000_000L, ModelCatalog.osirisNeural.minimumFileSizeBytes)
        assertEquals(100_000_000L, ModelCatalog.qwenFallback.minimumFileSizeBytes)
    }
}
