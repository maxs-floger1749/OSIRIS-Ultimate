package com.osiris.ultimate

internal enum class LocalModelId {
    OSIRIS_NEURAL,
    QWEN_FALLBACK
}

internal data class LocalModelDescriptor(
    val id: LocalModelId,
    val displayName: String,
    val fileName: String,
    val minimumFileSizeBytes: Long
)

/**
 * Model identity is inferred only from the selected document name.
 * Unknown names keep legacy Qwen import behavior for backward compatibility.
 */
internal object ModelCatalog {
    val osirisNeural = LocalModelDescriptor(
        id = LocalModelId.OSIRIS_NEURAL,
        displayName = "OSIRIS Neural",
        fileName = "osiris_neural.gguf",
        minimumFileSizeBytes = 1_000_000L
    )

    val qwenFallback = LocalModelDescriptor(
        id = LocalModelId.QWEN_FALLBACK,
        displayName = "Qwen (резервная модель)",
        fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
        minimumFileSizeBytes = 100_000_000L
    )

    fun fromSourceName(sourceName: String): LocalModelDescriptor {
        val normalized = sourceName.lowercase()
        return if (
            normalized.contains("osiris_neural") ||
            normalized.contains("osiris-neural") ||
            normalized.contains("osiris neural")
        ) {
            osirisNeural
        } else {
            qwenFallback
        }
    }
}
