package com.osiris.ultimate

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

/** Read-only lookup of scholarly metadata through the public Crossref REST API. */
internal class CrossrefResearchClient {
    fun search(query: String): CrossrefSearchResult {
        val connection = (URL(buildSearchUrl(query)).openConnection() as HttpURLConnection).apply {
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
                throw RetryableTaskException("Crossref временно недоступен (HTTP $status).")
            }
            if (status !in 200..299) throw IOException("Crossref вернул HTTP $status.")
            val payload = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_RESPONSE_BYTES) throw IOException("Ответ Crossref превысил допустимый размер.")
                    output.write(buffer, 0, count)
                }
                output.toString(Charsets.UTF_8.name())
            }
            return CrossrefSearchResult(available = true, works = parseWorks(payload))
        } finally {
            connection.disconnect()
        }
    }

    internal fun buildSearchUrl(query: String): String =
        "https://api.crossref.org/works?query.bibliographic=" +
            URLEncoder.encode(query, Charsets.UTF_8.name()) + "&rows=$MAX_WORKS"

    internal fun parseWorks(payload: String): List<CrossrefWork> {
        val items = JSONObject(payload).optJSONObject("message")?.optJSONArray("items")
            ?: return emptyList()
        return (0 until minOf(items.length(), MAX_WORKS)).mapNotNull { index ->
            val item = items.optJSONObject(index) ?: return@mapNotNull null
            val doi = item.optString("DOI").trim()
            if (!DOI_PATTERN.matches(doi)) return@mapNotNull null
            val titleArray = item.optJSONArray("title")
            val title = titleArray?.optString(0)?.trim().orEmpty()
            if (title.isBlank()) return@mapNotNull null
            val authors = item.optJSONArray("author")
            val authorNames = if (authors == null) emptyList() else
                (0 until minOf(authors.length(), 3)).mapNotNull authorLoop@{ authorIndex ->
                    val author = authors.optJSONObject(authorIndex) ?: return@authorLoop null
                    listOf(author.optString("given"), author.optString("family"))
                        .map { it.trim() }.filter { it.isNotBlank() }.joinToString(" ")
                        .takeIf { it.isNotBlank() }
                }
            val abstractText = cleanMarkup(item.optString("abstract")).take(MAX_ABSTRACT_CHARS)
            val year = extractYear(item)
            CrossrefWork(
                title = title.take(MAX_TITLE_CHARS),
                doi = doi,
                url = "https://doi.org/$doi",
                authors = authorNames,
                year = year,
                publisher = item.optString("publisher").takeIf { it.isNotBlank() }?.take(120),
                abstractText = abstractText
            )
        }
    }

    private fun extractYear(item: JSONObject): String? {
        val date = item.optJSONObject("published-print") ?: item.optJSONObject("published-online")
            ?: item.optJSONObject("created") ?: return null
        val parts = date.optJSONArray("date-parts")?.optJSONArray(0) ?: return null
        return parts.optInt(0).takeIf { it in 1500..2100 }?.toString()
    }

    private fun cleanMarkup(value: String): String = value
        .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
        .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'")
        .replace(Regex("\\s+"), " ").trim()

    companion object {
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 12_000
        private const val MAX_RESPONSE_BYTES = 1_000_000
        private const val MAX_WORKS = 5
        private const val MAX_TITLE_CHARS = 300
        private const val MAX_ABSTRACT_CHARS = 1_200
        private const val USER_AGENT = "OSIRIS-Ultimate/1.0 (Android; read-only scholarly metadata)"
        private val DOI_PATTERN = Regex("^10\\.\\d{4,9}/[-._;()/:A-Z0-9]+$", RegexOption.IGNORE_CASE)
    }
}

internal data class CrossrefSearchResult(val available: Boolean, val works: List<CrossrefWork>)
internal data class CrossrefWork(
    val title: String,
    val doi: String,
    val url: String,
    val authors: List<String>,
    val year: String?,
    val publisher: String?,
    val abstractText: String
)
