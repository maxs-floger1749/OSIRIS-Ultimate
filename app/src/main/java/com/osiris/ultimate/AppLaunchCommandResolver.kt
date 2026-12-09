package com.osiris.ultimate

import java.util.Locale

/** Parses only explicit requests to launch an installed application. */
internal object AppLaunchCommandResolver {
    fun resolve(message: String): String? {
        val normalized = message.trim()
        val lower = normalized.lowercase(Locale.ROOT)
        val prefixes = listOf("открой приложение ", "запусти приложение ", "открой app ", "launch app ")
        val prefix = prefixes.firstOrNull { lower.startsWith(it) } ?: return null
        val target = normalized.substring(prefix.length).trim().trimEnd('.', '!', '?').trim()
        return target.takeIf { it.isNotBlank() && it.length <= 80 }
    }
}
