package com.osiris.ultimate

import java.net.URI

/**
 * Finds exact repeated sentences across fetched pages.
 *
 * This is a narrow provenance/possible-syndication signal only. It does not
 * establish that a statement is true, independent, or semantically equivalent.
 */
internal data class ResearchPageSource(
    val title: String,
    val url: String,
    val text: String
)

internal data class RepeatedEvidenceSentence(
    val sentence: String,
    val sources: List<ResearchPageSource>
)

internal fun findRepeatedEvidenceSentences(
    pages: List<ResearchPageSource>,
    maxMatches: Int = 5
): List<RepeatedEvidenceSentence> {
    require(maxMatches >= 0) { "Maximum matches must not be negative." }
    val matches = linkedMapOf<String, Pair<String, MutableList<ResearchPageSource>>>()
    pages.forEach { page ->
        val host = runCatching { URI(page.url).host?.lowercase()?.removePrefix("www.") }.getOrNull()
            ?: return@forEach
        if (host.isBlank()) return@forEach
        val seenOnPage = mutableSetOf<String>()
        splitEvidenceSentences(page.text).forEach sentenceLoop@{ sentence ->
            val normalized = normalizeEvidenceSentence(sentence)
            if (normalized.length < MIN_NORMALIZED_CHARS || !seenOnPage.add(normalized)) {
                return@sentenceLoop
            }
            val entry = matches.getOrPut(normalized) { sentence to mutableListOf() }
            if (entry.second.none { existing ->
                    runCatching { URI(existing.url).host?.lowercase()?.removePrefix("www.") }.getOrNull() == host
                }
            ) {
                entry.second.add(page)
            }
        }
    }
    return matches.values
        .filter { (_, sources) -> sources.size >= MIN_DISTINCT_HOSTS }
        .take(maxMatches)
        .map { (sentence, sources) ->
            RepeatedEvidenceSentence(sentence.take(MAX_DISPLAY_SENTENCE_CHARS), sources.toList())
        }
}

private fun splitEvidenceSentences(text: String): List<String> =
    text.split(Regex("(?<=[.!?])\\s+|\\n+"))
        .map { it.trim() }
        .filter { it.length in MIN_SENTENCE_CHARS..MAX_SENTENCE_CHARS }

private fun normalizeEvidenceSentence(sentence: String): String =
    sentence.lowercase()
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

private const val MIN_SENTENCE_CHARS = 80
private const val MAX_SENTENCE_CHARS = 700
private const val MIN_NORMALIZED_CHARS = 60
private const val MIN_DISTINCT_HOSTS = 2
private const val MAX_DISPLAY_SENTENCE_CHARS = 240
