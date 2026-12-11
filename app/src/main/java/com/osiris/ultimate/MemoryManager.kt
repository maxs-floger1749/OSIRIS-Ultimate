package com.osiris.ultimate

import android.content.Context
import org.json.JSONArray

/**
 * Room-backed user-controlled long-term memory.
 *
 * Database operations are deliberately synchronous: callers must invoke this
 * manager from an IO/background executor. Legacy SharedPreferences facts are
 * imported once and removed only after the Room transaction succeeds.
 */
class MemoryManager(context: Context) {
    private val database = MemoryDatabase.get(context)
    private val dao = database.memoryDao()
    private val legacyPreferences = context.applicationContext.getSharedPreferences(
        LEGACY_PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun load(): List<MemoryFact> {
        migrateLegacyFactsIfNeeded()
        return dao.getAll()
            .filter { MemoryFactPolicy.isPersistable(it.text, it.createdAt, it.updatedAt) }
            .takeLast(MAX_FACTS)
    }

    @Synchronized
    fun remember(rawText: String): RememberResult {
        migrateLegacyFactsIfNeeded()
        val fact = MemoryFactPolicy.normalize(rawText)
        when (MemoryFactPolicy.validate(fact)) {
            MemoryFactPolicy.Validation.INVALID -> return RememberResult.INVALID
            MemoryFactPolicy.Validation.TOO_LONG -> return RememberResult.TOO_LONG
            MemoryFactPolicy.Validation.SENSITIVE -> return RememberResult.SENSITIVE
            MemoryFactPolicy.Validation.VALID -> Unit
        }

        val now = System.currentTimeMillis()
        val existing = dao.findByText(fact)
        if (existing != null) {
            dao.insert(existing.copy(text = fact, updatedAt = now))
            return RememberResult.UPDATED
        }

        val facts = dao.getAll()
        if (facts.size >= MAX_FACTS) {
            facts.minByOrNull { it.updatedAt }?.let { dao.deleteById(it.id) }
        }
        dao.insert(MemoryFact(text = fact, createdAt = now, updatedAt = now))
        return RememberResult.SAVED
    }

    @Synchronized
    fun forget(query: String): Boolean {
        migrateLegacyFactsIfNeeded()
        val needle = query.trim()
        if (needle.isBlank()) return false
        val facts = dao.getAll()
        val match = facts.firstOrNull { it.text.equals(needle, ignoreCase = true) }
            ?: facts.firstOrNull { it.text.contains(needle, ignoreCase = true) }
            ?: return false
        return dao.deleteById(match.id) > 0
    }

    @Synchronized
    fun clear() {
        migrateLegacyFactsIfNeeded()
        dao.clear()
    }

    private fun migrateLegacyFactsIfNeeded() {
        if (!legacyPreferences.contains(LEGACY_KEY_FACTS)) return
        val serialized = legacyPreferences.getString(LEGACY_KEY_FACTS, null)
        if (serialized.isNullOrBlank()) {
            legacyPreferences.edit().remove(LEGACY_KEY_FACTS).commit()
            return
        }

        // Merge legacy records idempotently. This also handles a partially completed
        // migration where Room already contains facts created by a newer app build.
        {
            val imported = runCatching {
                val array = JSONArray(serialized)
                val start = maxOf(0, array.length() - MAX_FACTS)
                buildList {
                    for (index in start until array.length()) {
                        val item = array.optJSONObject(index) ?: continue
                        val text = MemoryFactPolicy.normalize(item.optString("text"))
                        val createdAt = item.optLong("createdAt", 0L)
                        val updatedAt = item.optLong("updatedAt", createdAt)
                        if (MemoryFactPolicy.isPersistable(text, createdAt, updatedAt)) {
                            add(MemoryFact(text, createdAt, updatedAt))
                        }
                    }
                }
            }.getOrElse { emptyList() }
            database.runInTransaction {
                imported.forEach { legacyFact ->
                    val existing = dao.findByText(legacyFact.text)
                    if (existing == null) {
                        dao.insert(legacyFact)
                    } else if (legacyFact.updatedAt > existing.updatedAt) {
                        dao.insert(existing.copy(
                            text = legacyFact.text,
                            createdAt = minOf(existing.createdAt, legacyFact.createdAt),
                            updatedAt = legacyFact.updatedAt
                        ))
                    }
                }
            }
        }
        check(legacyPreferences.edit().remove(LEGACY_KEY_FACTS).commit()) {
            "Could not finalize migration of legacy memory."
        }
    }

    enum class RememberResult {
        SAVED,
        UPDATED,
        INVALID,
        TOO_LONG,
        SENSITIVE
    }

    companion object {
        private const val LEGACY_PREFERENCES_NAME = "osiris_long_term_memory"
        private const val LEGACY_KEY_FACTS = "facts"
        private const val MAX_FACTS = 50
    }
}
