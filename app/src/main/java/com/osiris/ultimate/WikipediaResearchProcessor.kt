package com.osiris.ultimate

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

        report(5, "Ищу материалы в интернете через Bing", null)
        report(25, "Ищу справочные материалы в Wikipedia", null)
        report(45, "Ищу библиографические записи в Crossref", null)
        report(65, "Сверяю научные метаданные через OpenAlex", null)
        val result = withContext(Dispatchers.IO) { fetchArticles(query) }
        report(85, "Формирую результат и список источников", result)
        report(100, "Исследование завершено", result)
    }

    private fun fetchArticles(query: String): String {
        val articles = runResearchSource { fetchWikipediaArticles(query) }
        val webSearch = runResearchSource { BingRssSearchClient().search(query) }
        val crossref = runResearchSource { CrossrefResearchClient().search(query) }
        val works = crossref.getOrNull()?.works.orEmpty()
        val openAlex = runResearchSource { OpenAlexResearchClient().search(query) }
        val openAlexWorks = openAlex.getOrNull()?.works.orEmpty()
        val selectedWebPages = selectDistinctWebHosts(
            webSearch.getOrNull()?.items.orEmpty(),
            MAX_FETCHED_WEB_PAGES
        )
        val fetchedPages = selectedWebPages.map { item ->
            item to runResearchSource { SafeWebPageFetcher().fetch(item.url) }
        }
        val sourceResults = listOf(articles, webSearch, crossref, openAlex)
        if (sourceResults.all { it.isFailure }) {
            val failures = sourceResults.mapNotNull { it.exceptionOrNull() }
            throw failures.firstOrNull { it is RetryableTaskException } ?: failures.first()
        }
            return buildString {
                append("Результаты исследования: ")
                append(query)
                append("\nИсточники: Bing Web Search RSS, русская Wikipedia, Crossref и OpenAlex. ")
                append("Записи Crossref подтверждают наличие публикации, но не истинность её выводов. ")
                append("Материал автоматически подобран и требует критической проверки.\n")
                if (webSearch.isFailure) {
                    append("\nВеб-поиск Bing: сервис временно недоступен; результаты остальных источников сохранены.\n")
                } else if (webSearch.getOrNull()?.items.isNullOrEmpty()) {
                    append("\nВеб-поиск Bing: подходящих результатов не найдено.\n")
                } else {
                    append("\nРезультаты веб-поиска (Bing):\n")
                    webSearch.getOrNull()?.items?.forEachIndexed { index, item ->
                        append("\n")
                        append(index + 1)
                        append(". ")
                        append(item.title)
                        append("\n")
                        if (item.snippet.isNotBlank()) append(item.snippet).append("\n")
                        append("Сайт: ")
                        append(item.domain)
                        append("\nИсточник: ")
                        append(item.url)
                        append("\n")
                    }

                    fetchedPages.forEachIndexed { index, (searchItem, pageResult) ->
                        if (pageResult.isSuccess) {
                            val page = pageResult.getOrThrow()
                            append("\nИзвлечённая веб-страница ")
                            append(index + 1)
                            append(": ")
                            append(page.title)
                            append("\n")
                            if (page.description.isNotBlank()) append(page.description).append("\n")
                            append(page.text)
                            append("\nИсходная ссылка: ")
                            append(page.sourceUrl)
                            append("\n")
                            page.canonicalUrl?.let {
                                append("Canonical: ").append(it).append("\n")
                            }
                        } else {
                            append("\nСтраница не загружена (")
                            append(searchItem.domain)
                            append("): ")
                            append(pageResult.exceptionOrNull()?.message ?: "ошибка загрузки")
                            append("\nСсылка сохранена: ")
                            append(searchItem.url)
                            append("\n")
                        }
                    }
                    append("\nОтбор страниц для извлечения: ")
                    append(selectedWebPages.size)
                    append(" разных веб-хостов (не более одного результата на хост). ")
                    append("Разные хосты сами по себе не доказывают независимость редакций; ")
                    append("автоматическая проверка истинности утверждений по этим материалам пока не выполняется.\n")
                }
                val pageEvidence = fetchedPages.mapNotNull { (searchItem, pageResult) ->
                    pageResult.getOrNull()?.let { page ->
                        ResearchPageSource(
                            title = page.title.ifBlank { searchItem.title },
                            url = page.sourceUrl,
                            text = page.text
                        )
                    }
                }
                val repeatedEvidence = findRepeatedEvidenceSentences(pageEvidence)
                if (repeatedEvidence.isNotEmpty()) {
                    append("\\nПовторяющиеся фрагменты между загруженными страницами (сигнал возможного общего текста, не подтверждение факта):\\n")
                    repeatedEvidence.forEachIndexed { index, match ->
                        append(index + 1).append(". ")
                        append(match.sentence).append("\\n")
                        match.sources.forEach { source ->
                            append("   — ").append(source.title).append(": ").append(source.url).append("\\n")
                        }
                    }
                } else if (pageEvidence.size > 1) {
                    append("\\nТочных повторяющихся предложений между загруженными страницами не обнаружено. Это не исключает пересказ, перевод или смысловое совпадение.\\n")
                }
                if (articles.isFailure) {
                    append("\nWikipedia: сервис временно недоступен; остальные источники обработаны независимо.\n")
                } else if (articles.getOrNull().isNullOrEmpty()) {
                    append("\nWikipedia: подходящих статей не найдено.\n")
                }
                articles.getOrNull().orEmpty().forEachIndexed { index, article ->
                    append("\nWikipedia ")
                    append(index + 1)
                    append(". ")
                    append(article.title)
                    append("\n")
                    append(article.extract.take(MAX_DISPLAY_EXTRACT_CHARS))
                    append("\nИсточник: ")
                    append(article.url)
                    append("\n")
                }
                if (crossref.isFailure) {
                    append("\nCrossref: каталог временно недоступен; справочная часть приведена отдельно.\n")
                } else if (works.isEmpty()) {
                    append("\nCrossref: подходящих библиографических записей не найдено.\n")
                } else {
                    append("\nНаучные публикации (Crossref):\n")
                    works.forEachIndexed { index, work ->
                        append("\n")
                        append(index + 1)
                        append(". ")
                        append(work.title)
                        work.year?.let { append(" ($it)") }
                        append("\n")
                        if (work.authors.isNotEmpty()) append("Авторы: ${work.authors.joinToString(", ")}\n")
                        work.publisher?.let { append("Издатель: $it\n") }
                        if (work.abstractText.isNotBlank()) append(work.abstractText).append("\n")
                        append("DOI: ")
                        append(work.url)
                        append("\n")
                    }
                }

                val knownDois = works.map { it.doi.lowercase() }.toSet()
                val additionalWorks = excludeCrossrefDuplicates(openAlexWorks, knownDois)
                if (openAlex.isFailure) {
                    append("\nOpenAlex: каталог временно недоступен; результаты других источников сохранены.\n")
                } else if (additionalWorks.isEmpty()) {
                    append("\nOpenAlex: дополнительных подходящих записей не найдено.\n")
                } else {
                    append("\nДополнительные научные записи (OpenAlex):\n")
                    additionalWorks.forEachIndexed { index, work ->
                        append("\n")
                        append(index + 1)
                        append(". ")
                        append(work.title)
                        work.year?.let { append(" ($it)") }
                        append("\n")
                        if (work.authors.isNotEmpty()) append("Авторы: ${work.authors.joinToString(", ")}\n")
                        work.source?.let { append("Издание: $it\n") }
                        if (work.abstractText.isNotBlank()) append(work.abstractText).append("\n")
                        append("OpenAlex: ")
                        append(work.url)
                        append("\n")
                    }
                }
            }.take(MAX_OUTPUT_CHARS)
    }

    private fun fetchWikipediaArticles(query: String): List<WikipediaArticle> {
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
            if (status !in 200..299) throw IOException("Wikipedia вернула HTTP $status.")
            val payload = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_RESPONSE_BYTES) throw IOException("Ответ Wikipedia превысил допустимый размер.")
                    output.write(buffer, 0, count)
                }
                output.toString(Charsets.UTF_8.name())
            }
            return parseArticles(payload)
        } catch (error: JSONException) {
            throw IOException("Не удалось разобрать ответ Wikipedia.", error)
        } finally {
            connection.disconnect()
        }
    }
    internal fun buildSearchUrl(query: String): String {
        val encodedQuery = URLEncoder.encode(query, Charsets.UTF_8.name())
        return "https://ru.wikipedia.org/w/api.php" +
            "?action=query" +
            "&generator=search" +
            "&gsrsearch=$encodedQuery" +
            "&gsrlimit=5" +
            "&prop=extracts" +
            "&exintro=1" +
            "&explaintext=1" +
            "&exchars=$MAX_EXTRACT_CHARS" +
            "&inprop=url" +
            "&format=json" +
            "&utf8=1" +
            "&redirects=1"
    }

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
        private const val MAX_DISPLAY_EXTRACT_CHARS = 2_000
        private const val MAX_OUTPUT_CHARS = 18_000
        private const val MAX_ARTICLES = 5
        private const val MAX_FETCHED_WEB_PAGES = 2
        private const val USER_AGENT = "OSIRIS-Ultimate/1.0 (Android; read-only Wikipedia research)"
    }
}

internal data class WikipediaArticle(val title: String, val extract: String, val url: String)
