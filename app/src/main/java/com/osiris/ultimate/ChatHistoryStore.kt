package com.osiris.ultimate

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stores a bounded local transcript in app-private SharedPreferences.
 * The corresponding preference file is excluded from Android backups.
 */
data class ChatMessage(
    val role: String,
    val content: String,
    val createdAt: Long
) {
    companion object {
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
    }
}

/** Enforces both per-message and aggregate limits before data reaches storage or prompts. */
internal object ChatHistoryPolicy {
    const val MAX_MESSAGES = 150
    const val MAX_MESSAGE_CHARS = 32_000
    const val MAX_TOTAL_CHARS = 120_000

    fun selectRecent(messages: List<ChatMessage>): List<ChatMessage> {
        val selected = ArrayList<ChatMessage>()
        var totalChars = 0
        messages.asReversed().forEach { message ->
            if (selected.size >= MAX_MESSAGES) return@forEach
            if (message.role != ChatMessage.ROLE_USER &&
                message.role != ChatMessage.ROLE_ASSISTANT
            ) return@forEach
            if (message.content.isBlank() || message.content.length > MAX_MESSAGE_CHARS) return@forEach
            if (totalChars + message.content.length > MAX_TOTAL_CHARS) return@forEach
            selected.add(message)
            totalChars += message.content.length
        }
        return selected.asReversed()
    }

    fun boundForStorage(message: ChatMessage): ChatMessage? {
        if (message.role != ChatMessage.ROLE_USER &&
            message.role != ChatMessage.ROLE_ASSISTANT
        ) return null
        if (message.content.isBlank()) return null
        val content = if (message.content.length <= MAX_MESSAGE_CHARS) {
            message.content
        } else {
            message.content.take(MAX_MESSAGE_CHARS - 1) + "…"
        }
        return message.copy(content = content)
    }
}

class ChatHistoryStore(context: Context) {

    private val preferences = context.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun load(): List<ChatMessage> {
        val serialized = preferences.getString(KEY_MESSAGES, null) ?: return emptyList()

        return try {
            val array = JSONArray(serialized)
            val messages = ArrayList<ChatMessage>(minOf(array.length(), ChatHistoryPolicy.MAX_MESSAGES))
            val startIndex = maxOf(0, array.length() - ChatHistoryPolicy.MAX_MESSAGES)
            for (index in startIndex until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val role = item.optString("role")
                val content = item.optString("content")
                if (role != ChatMessage.ROLE_USER && role != ChatMessage.ROLE_ASSISTANT) continue
                if (content.isBlank() || content.length > ChatHistoryPolicy.MAX_MESSAGE_CHARS) continue
                messages.add(
                    ChatMessage(
                        role = role,
                        content = content,
                        createdAt = item.optLong("createdAt", 0L)
                    )
                )
            }
            ChatHistoryPolicy.selectRecent(messages)
        } catch (_: Exception) {
            // A damaged history must never prevent the chat screen from opening.
            emptyList()
        }
    }

    @Synchronized
    fun append(message: ChatMessage) {
        val bounded = ChatHistoryPolicy.boundForStorage(message) ?: return
        val updated = ChatHistoryPolicy.selectRecent(load() + bounded)
        val array = JSONArray()

        updated.forEach { entry ->
            array.put(
                JSONObject()
                    .put("role", entry.role)
                    .put("content", entry.content)
                    .put("createdAt", entry.createdAt)
            )
        }

        // apply() updates the in-memory preference immediately and writes to disk
        // asynchronously, avoiding disk I/O on Android's main thread.
        preferences.edit().putString(KEY_MESSAGES, array.toString()).apply()
    }

    companion object {
        private const val PREFERENCES_NAME = "osiris_chat_history"
        private const val KEY_MESSAGES = "messages"
    }
}
