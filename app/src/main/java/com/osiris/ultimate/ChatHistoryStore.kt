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
            val messages = ArrayList<ChatMessage>(minOf(array.length(), MAX_MESSAGES))

            val startIndex = maxOf(0, array.length() - MAX_MESSAGES)
            for (index in startIndex until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val role = item.optString("role")
                val content = item.optString("content")

                if (role != ChatMessage.ROLE_USER &&
                    role != ChatMessage.ROLE_ASSISTANT
                ) {
                    continue
                }
                if (content.isBlank()) continue

                messages.add(
                    ChatMessage(
                        role = role,
                        content = content,
                        createdAt = item.optLong("createdAt", 0L)
                    )
                )
            }
            messages
        } catch (_: Exception) {
            // A damaged history must never prevent the chat screen from opening.
            emptyList()
        }
    }

    @Synchronized
    fun append(message: ChatMessage) {
        if (message.content.isBlank()) return
        require(
            message.role == ChatMessage.ROLE_USER ||
                message.role == ChatMessage.ROLE_ASSISTANT
        ) { "Unsupported chat message role" }

        val updated = (load() + message).takeLast(MAX_MESSAGES)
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
        private const val MAX_MESSAGES = 150
    }
}
