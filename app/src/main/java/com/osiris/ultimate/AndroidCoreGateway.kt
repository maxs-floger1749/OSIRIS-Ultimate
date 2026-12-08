package com.osiris.ultimate

import org.json.JSONObject
import java.util.UUID

/**
 * The Android UI crosses this boundary before dispatching a user chat turn.
 * Specialist implementations consume the same versioned envelope.
 */
object AndroidCoreGateway {
    const val CHAT_SEND = "chat.send"
    private const val MAX_MESSAGE_CHARS = 32_000

    data class ChatInput(val requestId: String, val text: String)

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
