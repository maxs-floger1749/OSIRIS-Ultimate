package com.osiris.ultimate

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

/** Read-only scholarly discovery; the search query is sent to OpenAlex, but no API key is required. */
internal class OpenAlexResearchClient(
    private val connectionFactory: (URL) -> HttpURLConnection = {
        it.openConnection() as HttpURLConnection
    }
) {
    fun search(query: String): OpenAlexSearchResult {
        require(query.isNotBlank() && query.length <= MAX_QUERY_CHARS) { "Invalid OpenAlex query." }
        val connection = connectionFactory(URL(buildSearchUrl(query))).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            val status = connection.responseCode
            if (status == 429 || status >= 500) {
                throw RetryableTaskException("OpenAlex временно недоступен (HTTP $status).")
            }
            if (status !in 200..299) throw IOException("OpenAlex вернул HTTP $status.")
            val payload = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_RESPONSE_BYTES) {
                        throw IOException("Ответ OpenAlex превысил допустимый размер.")
                    }
                    output.write(buffer, 0, count)
                }
                output.toString(Charsets.UTF_8.name())
            }
            return OpenAlexSearchResult(parseWorks(payload))
        } finally {
            connection.disconnect()
        }
    }

    internal fun buildSearchUrl(query: String): String =
        "https://api.openalex.org/works?search=" +
            URLEncoder.encode(query, Charsets.UTF_8.name()) +
            "&per-page=$MAX_WORKS&select=id,doi,title,publication_year,authorships,primary_location,abstract_inverted_index,cited_by_count"

    internal fun parseWorks(payload: String): List<OpenAlexWork> {
        val results = JSONObject(payload).optJSONArray("results") ?: return emptyList()
        val seen = mutableSetOf<String>()
        return (0 until minOf(results.length(), MAX_WORKS)).mapNotNull { index ->
            val item = results.optJSONObject(index) ?: return@mapNotNull null
            val title = item.optString("title").trim().take(MAX_TITLE_CHARS)
            val id = item.optString("id").trim()
            if (title.isBlank() || !OPENALEX_ID.matches(id)) return@mapNotNull null
            val doiValue = item.optString("doi").trim()
            val doi = doiValue.takeIf { it.startsWith("https://doi.org/", ignoreCase = true) }
                ?.substringAfter("doi.org/")
                ?.takeIf(DOI_PATTERN::matches)
            val identity = doi?.lowercase() ?: id
            if (!seen.add(identity)) return@mapNotNull null

            val authorships = item.optJSONArray("authorships")
            val authors = if (authorships == null) emptyList() else
                (0 until minOf(authorships.length(), MAX_AUTHORS)).mapNotNull { authorIndex ->
                    authorships.optJSONObject(authorIndex)
                        ?.optJSONObject("author")
                        ?.optString("display_name")
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?.take(120)
                }
            val location = item.optJSONObject("primary_location")
            val landingPage = location?.optString("landing_page_url")?.takeIf(::isSafeHttpsUrl)
            val url = landingPage ?: doi?.let { "https://doi.org/$it" } ?: id
            val source = location?.optJSONObject("source")?.optString("display_name")
                ?.takeIf { it.isNotBlank() }?.take(160)
            val year = item.optInt("publication_year").takeIf { it in 1500..2100 }?.toString()
            OpenAlexWork(
                title = title,
                url = url,
                doi = doi,
                year = year,
                authors = authors,
                source = source,
                abstractText = reconstructAbstract(item.optJSONObject("abstract_inverted_index"))
            )
        }
    }

    private fun reconstructAbstract(index: JSONObject?): String {
        if (index == null) return ""
        val words = sortedMapOf<Int, String>()
        val keys = index.keys()
        while (keys.hasNext() && words.size < MAX_ABSTRACT_WORDS) {
            val word = keys.next().take(100)
            val positions = index.optJSONArray(word) ?: continue
            for (positionIndex in 0 until minOf(positions.length(), MAX_ABSTRACT_WORDS)) {
                val position = positions.optInt(positionIndex, -1)
                if (position in 0 until MAX_ABSTRACT_WORDS && !words.containsKey(position)) words[position] = word
            }
        }
        return words.values.joinToString(" ").take(MAX_ABSTRACT_CHARS)
    }

    private fun isSafeHttpsUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() && uri.userInfo == null
    }.getOrDefault(false)

    companion object {
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 12_000
        private const val MAX_RESPONSE_BYTES = 1_000_000
        private const val MAX_WORKS = 5
        private const val MAX_AUTHORS = 3
        private const val MAX_TITLE_CHARS = 300
        private const val MAX_ABSTRACT_CHARS = 1_500
        private const val MAX_ABSTRACT_WORDS = 2_000
        private const val MAX_QUERY_CHARS = 300
        private const val USER_AGENT = "OSIRIS-Ultimate/1.0 (Android; read-only scholarly discovery)"
        private val OPENALEX_ID = Regex("^https://openalex\\.org/W[0-9]+$")
        private val DOI_PATTERN = Regex("^10\\.\\d{4,9}/[-._;()/:A-Z0-9]+$", RegexOption.IGNORE_CASE)
    }
}

/**
 * Removes records already present in Crossref while retaining OpenAlex records
 * that do not expose a DOI. DOI matching is case-insensitive.
 */
internal fun excludeCrossrefDuplicates(
    openAlexWorks: List<OpenAlexWork>,
    crossrefDois: Set<String>
): List<OpenAlexWork> {
    val normalizedDois = crossrefDois.map { it.lowercase() }.toSet()
    return openAlexWorks.filter { work ->
        work.doi == null || work.doi.lowercase() !in normalizedDois
    }
}

internal data class OpenAlexSearchResult(val works: List<OpenAlexWork>)
internal data class OpenAlexWork(
    val title: String,
    val url: String,
    val doi: String?,
    val year: String?,
    val authors: List<String>,
    val source: String?,
    val abstractText: String
)
