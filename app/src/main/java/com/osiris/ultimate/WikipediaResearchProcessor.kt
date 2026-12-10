package com.osiris.ultimate

import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONException
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Performs bounded, read-only research against the public Russian Wikipedia API. */
internal class WikipediaResearchProcessor : BackgroundTaskProcessor {
    override suspend fun execute(
        task: BackgroundTaskStore.Task,
        report: suspend (Int, String, String?) -> Unit
    ) {
        val query = task.goal.trim()
        require(query.isNotBlank() && query.length <= BackgroundTaskCommandResolver.MAX_QUERY_CHARS) {
            "Research query is empty or too long."
        }

        report(5, "Подключаюсь к Wikipedia", null)
        val result = withContext(Dispatchers.IO) { fetchArticles(query) }
        report(85, "Формирую результат исследования", result)
        report(100, "Исследование завершено", result)
    }

    private fun fetchArticles(query: String): String {
        val url = buildSearchUrl(query)
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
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
                throw RetryableTaskException("Wikipedia временно недоступна (HTTP $status).")
            }
            if (status !in 200..299) {
                throw IOException("Wikipedia вернула HTTP $status.")
            }

            val payload = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_RESPONSE_BYTES) {
                        throw IOException("Ответ Wikipedia превысил допустимый размер.")
                    }
                    output.write(buffer, 0, count)
                }
                output.toString(Charsets.UTF_8.name())
            }
            val articles = parseArticles(payload)
            if (articles.isEmpty()) {
                return "Wikipedia не вернула подходящих статей по запросу «$query»."
            }
            return buildString {
                append("Поиск по русской Wikipedia: ")
                append(query)
                append("\nМатериал получен автоматически; это справочная подборка, а не независимая проверка фактов.\n")
                articles.forEachIndexed { index, article ->
                    append("\n")
                    append(index + 1)
                    append(". ")
                    append(article.title)
                    append("\n")
                    append(article.extract.take(MAX_EXTRACT_CHARS))
                    append("\nИсточник: ")
                    append(article.url)
                    append("\n")
                }
            }.take(MAX_OUTPUT_CHARS)
        } catch (error: JSONException) {
            throw IOException("Не удалось разобрать ответ Wikipedia.", error)
        } finally {
            connection.disconnect()
        }
    }

    internal fun buildSearchUrl(query: String): String =
        Uri.Builder()
            .scheme("https")
            .authority("ru.wikipedia.org")
            .appendPath("w")
            .appendPath("api.php")
            .appendQueryParameter("action", "query")
            .appendQueryParameter("generator", "search")
            .appendQueryParameter("gsrsearch", query)
            .appendQueryParameter("gsrlimit", "5")
            .appendQueryParameter("prop", "extracts")
            .appendQueryParameter("exintro", "1")
            .appendQueryParameter("explaintext", "1")
            .appendQueryParameter("exchars", MAX_EXTRACT_CHARS.toString())
            .appendQueryParameter("inprop", "url")
            .appendQueryParameter("format", "json")
            .appendQueryParameter("utf8", "1")
            .appendQueryParameter("redirects", "1")
            .build()
            .toString()

    internal fun parseArticles(payload: String): List<WikipediaArticle> {
        val root = JSONObject(payload)
        val pages = root.optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
        val keys = pages.keys().asSequence().toList()
        return keys.mapNotNull { key ->
            val page = pages.optJSONObject(key) ?: return@mapNotNull null
            val title = page.optString("title").trim()
            val extract = page.optString("extract").trim()
            if (title.isBlank() || extract.isBlank()) return@mapNotNull null
            val url = page.optString("fullurl").takeIf { it.startsWith("https://ru.wikipedia.org/") }
                ?: "https://ru.wikipedia.org/wiki/" + URLEncoder.encode(title.replace(' ', '_'), Charsets.UTF_8.name()).replace("+", "%20")
            IndexedWikipediaArticle(
                index = page.optInt("index", Int.MAX_VALUE),
                article = WikipediaArticle(title, extract, url)
            )
        }.sortedBy { it.index }.map { it.article }.take(MAX_ARTICLES)
    }

    internal data class IndexedWikipediaArticle(val index: Int, val article: WikipediaArticle)

    companion object {
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000
        private const val MAX_RESPONSE_BYTES = 1_000_000
        private const val MAX_EXTRACT_CHARS = 3_000
        private const val MAX_OUTPUT_CHARS = 18_000
        private const val MAX_ARTICLES = 5
        private const val USER_AGENT = "OSIRIS-Ultimate/1.0 (Android; read-only Wikipedia research)"
    }
}

internal data class WikipediaArticle(val title: String, val extract: String, val url: String)
