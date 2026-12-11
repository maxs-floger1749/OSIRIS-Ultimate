package com.osiris.ultimate

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/** Bounded, read-only web discovery through Bing's public RSS search endpoint. */
internal class BingRssSearchClient(
    private val connectionFactory: (URL) -> HttpURLConnection = {
        it.openConnection() as HttpURLConnection
    }
) {
    fun search(query: String): BingSearchResult {
        require(query.isNotBlank() && query.length <= MAX_QUERY_CHARS) { "Invalid web search query." }
        val connection = connectionFactory(URL(buildSearchUrl(query))).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            setRequestProperty("Accept", "application/rss+xml, application/xml")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            val status = connection.responseCode
            if (status == 429 || status >= 500) {
                throw RetryableTaskException("Веб-поиск временно недоступен (HTTP $status).")
            }
            if (status !in 200..299) throw IOException("Веб-поиск вернул HTTP $status.")
            val payload = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_RESPONSE_BYTES) {
                        throw IOException("Ответ веб-поиска превысил допустимый размер.")
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray().toString(Charsets.UTF_8)
            }
            return BingSearchResult(parseResults(payload))
        } finally {
            connection.disconnect()
        }
    }

    internal fun buildSearchUrl(query: String): String =
        "https://www.bing.com/search?format=rss&count=$MAX_RESULTS&q=" +
            URLEncoder.encode(query, Charsets.UTF_8.name())

    internal fun parseResults(payload: String): List<BingSearchItem> {
        require(payload.length <= MAX_RESPONSE_BYTES) { "Search response is too large." }
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            isXIncludeAware = false
            isExpandEntityReferences = false
        }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        val document = builder.parse(InputSource(StringReader(payload)))
        val nodes = document.getElementsByTagName("item")
        val seen = mutableSetOf<String>()
        return (0 until minOf(nodes.length, MAX_RESULTS)).mapNotNull { index ->
            val item = nodes.item(index)
            val title = item.textOf("title").cleanText(MAX_TITLE_CHARS)
            val url = item.textOf("link").trim().take(MAX_URL_CHARS)
            val snippet = item.textOf("description").cleanText(MAX_SNIPPET_CHARS)
            if (title.isBlank() || !isSafeHttpsUrl(url) || !seen.add(url)) {
                null
            } else {
                val host = URI(url).host ?: return@mapNotNull null
                BingSearchItem(title, url, snippet, host)
            }
        }
    }

    private fun org.w3c.dom.Node.textOf(tag: String): String =
        (this as? org.w3c.dom.Element)
            ?.getElementsByTagName(tag)
            ?.item(0)
            ?.textContent
            .orEmpty()

    private fun String.cleanText(limit: Int): String =
        replace(Regex("<[^>]{0,500}>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(limit)

    private fun isSafeHttpsUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            uri.userInfo == null
    }.getOrDefault(false)

    companion object {
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 12_000
        private const val MAX_RESPONSE_BYTES = 512_000
        private const val MAX_RESULTS = 5
        private const val MAX_QUERY_CHARS = 300
        private const val MAX_TITLE_CHARS = 300
        private const val MAX_SNIPPET_CHARS = 1_000
        private const val MAX_URL_CHARS = 2_048
        private const val USER_AGENT = "OSIRIS-Ultimate/1.0 (Android; read-only web discovery)"
    }
}

/**
 * Selects at most one search result per normalized hostname so page extraction
 * does not spend its small fetch budget on duplicate pages from one host.
 * Distinct hosts are not, by themselves, proof of editorial independence.
 */
internal fun selectDistinctWebHosts(
    items: List<BingSearchItem>,
    limit: Int
): List<BingSearchItem> {
    require(limit >= 0) { "Limit must not be negative." }
    val seenHosts = mutableSetOf<String>()
    return items.filter { item ->
        val host = item.domain.trim().lowercase().removePrefix("www.")
        host.isNotBlank() && seenHosts.add(host)
    }.take(limit)
}

internal data class BingSearchResult(val items: List<BingSearchItem>)
internal data class BingSearchItem(
    val title: String,
    val url: String,
    val snippet: String,
    val domain: String
)
