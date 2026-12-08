package com.osiris.ultimate

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Explicit, user-controlled long-term facts.
 *
 * Facts are kept in app-private storage and are not inferred from arbitrary
 * conversation text. The user must issue a remember command to add one.
 */
data class MemoryFact(
    val text: String,
    val createdAt: Long,
    val updatedAt: Long
)

class MemoryStore(context: Context) {

    private val preferences = context.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun load(): List<MemoryFact> {
        val serialized = preferences.getString(KEY_FACTS, null) ?: return emptyList()
        return try {
            val array = JSONArray(serialized)
            val facts = ArrayList<MemoryFact>(minOf(array.length(), MAX_FACTS))
            val start = maxOf(0, array.length() - MAX_FACTS)
            for (index in start until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val text = item.optString("text").trim()
                if (text.isBlank() || text.length > MAX_FACT_LENGTH) continue
                facts.add(
                    MemoryFact(
                        text = text,
                        createdAt = item.optLong("createdAt", 0L),
                        updatedAt = item.optLong("updatedAt", 0L)
                    )
                )
            }
            facts
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun remember(rawText: String): RememberResult {
        val fact = rawText.trim().replace(Regex("\\s+"), " ")
        if (fact.isBlank()) return RememberResult.INVALID
        if (fact.length > MAX_FACT_LENGTH) return RememberResult.TOO_LONG
        if (SENSITIVE_PATTERN.containsMatchIn(fact)) return RememberResult.SENSITIVE

        val now = System.currentTimeMillis()
        val facts = load().toMutableList()
        val existingIndex = facts.indexOfFirst {
            it.text.equals(fact, ignoreCase = true)
        }
        if (existingIndex >= 0) {
            val previous = facts[existingIndex]
            facts[existingIndex] = previous.copy(text = fact, updatedAt = now)
        } else {
            facts.add(MemoryFact(fact, now, now))
        }
        save(facts.takeLast(MAX_FACTS))
        return if (existingIndex >= 0) RememberResult.UPDATED else RememberResult.SAVED
    }

    @Synchronized
    fun forget(query: String): Boolean {
        val needle = query.trim()
        if (needle.isBlank()) return false
        val facts = load().toMutableList()
        val index = facts.indexOfFirst { it.text.equals(needle, ignoreCase = true) }
            .takeIf { it >= 0 }
            ?: facts.indexOfFirst { it.text.contains(needle, ignoreCase = true) }
        if (index < 0) return false
        facts.removeAt(index)
        save(facts)
        return true
    }

    @Synchronized
    fun clear() {
        preferences.edit().remove(KEY_FACTS).apply()
    }

    private fun save(facts: List<MemoryFact>) {
        val array = JSONArray()
        facts.forEach { fact ->
            array.put(
                JSONObject()
                    .put("text", fact.text)
                    .put("createdAt", fact.createdAt)
                    .put("updatedAt", fact.updatedAt)
            )
        }
        preferences.edit().putString(KEY_FACTS, array.toString()).apply()
    }

    enum class RememberResult {
        SAVED,
        UPDATED,
        INVALID,
        TOO_LONG,
        SENSITIVE
    }

    companion object {
        private const val PREFERENCES_NAME = "osiris_long_term_memory"
        private const val KEY_FACTS = "facts"
        private const val MAX_FACTS = 50
        private const val MAX_FACT_LENGTH = 500

        // Never store obvious credentials or financial authentication data.
        private val SENSITIVE_PATTERN = Regex(
            "(?i)(password|парол[ья]|passcode|пин-код|pin\\s*code|api[_ -]?key|secret[_ -]?key|access[_ -]?token|токен доступа|cvv|cvc|номер карты|card number)"
        )
    }
}
