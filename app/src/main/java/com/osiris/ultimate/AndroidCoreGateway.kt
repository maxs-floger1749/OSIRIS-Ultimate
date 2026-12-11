package com.osiris.ultimate

import org.json.JSONObject
import java.util.UUID

/**
 * The Android UI crosses this boundary before dispatching a user chat turn.
 * Specialist implementations consume the same versioned envelope.
 */
object AndroidCoreGateway {
    const val CHAT_SEND = "chat.send"
    const val ANALYST_CSV_ANALYZE = "analyst.csv.analyze"
    private const val MAX_MESSAGE_CHARS = 32_000

    data class ChatInput(val requestId: String, val text: String)
    data class CsvInput(val requestId: String, val sourceName: String, val csvText: String)

    fun createChatRequest(text: String): JSONObject {
        if (text.isBlank()) throw CoreProtocol.ProtocolException("message must not be blank")
        if (text.length > MAX_MESSAGE_CHARS) {
            throw CoreProtocol.ProtocolException("message exceeds the 32000 character limit")
        }
        return CoreProtocol.newRequest(
            requestId = UUID.randomUUID().toString(),
            operation = CHAT_SEND,
            payload = JSONObject().put("text", text)
        )
    }

    fun createCsvAnalysisRequest(sourceName: String, csvText: String): JSONObject {
        if (csvText.isBlank() || csvText.length > CsvAnalyzer.MAX_INPUT_CHARS) {
            throw CoreProtocol.ProtocolException("CSV must be non-empty and no larger than 512 KiB")
        }
        return CoreProtocol.newRequest(
            requestId = UUID.randomUUID().toString(),
            operation = ANALYST_CSV_ANALYZE,
            payload = JSONObject().put("source_name", sourceName.take(128)).put("csv_text", csvText)
        )
    }

    fun readCsvAnalysisRequest(envelope: JSONObject): CsvInput {
        val request = CoreProtocol.parseRequest(envelope)
        if (request.getString("operation") != ANALYST_CSV_ANALYZE) {
            throw CoreProtocol.ProtocolException("unsupported Android Analyst operation")
        }
        val payload = request.getJSONObject("payload")
        val sourceName = payload.opt("source_name")
        val csvText = payload.opt("csv_text")
        if (sourceName !is String || csvText !is String || csvText.isBlank() ||
            csvText.length > CsvAnalyzer.MAX_INPUT_CHARS) {
            throw CoreProtocol.ProtocolException("invalid CSV analysis payload")
        }
        return CsvInput(request.getString("request_id"), sourceName, csvText)
    }

    fun readChatRequest(envelope: JSONObject): ChatInput {
        val request = CoreProtocol.parseRequest(envelope)
        if (request.getString("operation") != CHAT_SEND) {
            throw CoreProtocol.ProtocolException("unsupported Android chat operation")
        }
        val text = request.getJSONObject("payload").opt("text")
        if (text !is String || text.isBlank() || text.length > MAX_MESSAGE_CHARS) {
            throw CoreProtocol.ProtocolException("payload.text must be a non-empty message up to 32000 characters")
        }
        return ChatInput(request.getString("request_id"), text)
    }
}
