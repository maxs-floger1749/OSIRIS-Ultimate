package com.osiris.ultimate

import java.util.Locale

/** Recognizes only explicit search handoff commands; ordinary questions stay in chat. */
internal object WebSearchCommandResolver {
    const val MAX_QUERY_CHARS = 300

    private val prefixes = listOf(
        "найди в интернете ",
        "поищи в интернете ",
        "найди в сети ",
        "поищи в сети ",
        "search web ",
        "search online "
    )

    fun resolve(message: String): String? {
        val normalized = message.trim()
        val lower = normalized.lowercase(Locale.ROOT)
        val prefix = prefixes.firstOrNull(lower::startsWith) ?: return null
        val query = normalized.drop(prefix.length).trim()
        if (query.isEmpty() || query.length > MAX_QUERY_CHARS) return null
        if (query.any { it.isISOControl() }) return null
        return query
    }
}
