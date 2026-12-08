package com.osiris.ultimate

import org.json.JSONObject

/**
 * Android-side Core operation router.
 *
 * The UI submits versioned envelopes; this boundary validates and dispatches
 * operations to platform adapters, then returns the same versioned response
 * shape used by the shared Python reference implementation.
 */
class AndroidCoreDispatcher(
    private val chatHandler: (String) -> String,
    private val csvHandler: (String, String) -> String
) {
    fun dispatch(envelope: JSONObject): JSONObject {
        val request = CoreProtocol.parseRequest(envelope)
        val requestId = request.getString("request_id")
        return when (request.getString("operation")) {
            AndroidCoreGateway.CHAT_SEND -> dispatchChat(request, requestId)
            AndroidCoreGateway.ANALYST_CSV_ANALYZE -> dispatchCsv(request, requestId)
            else -> CoreProtocol.failure(
                requestId,
                "UNSUPPORTED_OPERATION",
                "The requested operation is not supported on Android."
            )
        }
    }

    private fun dispatchChat(request: JSONObject, requestId: String): JSONObject {
        val text = request.getJSONObject("payload").opt("text")
        if (text !is String || text.isBlank() || text.length > MAX_CHAT_CHARS) {
            return CoreProtocol.failure(
                requestId,
                "INVALID_PAYLOAD",
                "payload.text must be a non-empty message up to 32000 characters."
            )
        }
        return try {
            val reply = chatHandler(text)
            if (reply.isBlank()) {
                CoreProtocol.failure(requestId, "EMPTY_REPLY", "The chat engine returned an empty reply.")
            } else {
                CoreProtocol.success(requestId, JSONObject().put("text", reply))
            }
        } catch (error: Exception) {
            CoreProtocol.failure(
                requestId,
                "CHAT_HANDLER_FAILED",
                (error.message ?: "The chat engine failed.").take(MAX_ERROR_CHARS).ifBlank { "The chat engine failed." }
            )
        }
    }

    private fun dispatchCsv(request: JSONObject, requestId: String): JSONObject {
        val payload = request.getJSONObject("payload")
        val sourceName = payload.opt("source_name")
        val csvText = payload.opt("csv_text")
        if (sourceName !is String || csvText !is String ||
            csvText.isBlank() || csvText.length > CsvAnalyzer.MAX_INPUT_CHARS
        ) {
            return CoreProtocol.failure(
                requestId,
                "INVALID_PAYLOAD",
                "CSV payload is invalid or exceeds the 512 KiB limit."
            )
        }
        return try {
            val report = csvHandler(sourceName.take(128), csvText)
            CoreProtocol.success(requestId, JSONObject().put("report", report))
        } catch (error: Exception) {
            CoreProtocol.failure(
                requestId,
                "ANALYST_FAILED",
                (error.message ?: "CSV analysis failed.").take(MAX_ERROR_CHARS).ifBlank { "CSV analysis failed." }
            )
        }
    }

    companion object {
        private const val MAX_CHAT_CHARS = 32_000
        private const val MAX_ERROR_CHARS = 512
    }
}
