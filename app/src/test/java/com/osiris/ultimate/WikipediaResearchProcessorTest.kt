package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WikipediaResearchProcessorTest {
    private val processor = WikipediaResearchProcessor()

    @Test
    fun parsesSearchResultsInRelevanceOrderAndSkipsEmptyExtracts() {
        val payload = """{
          "query":{"pages":{
            "2":{"pageid":2,"index":2,"title":"Вторая статья","extract":"Описание второй","fullurl":"https://ru.wikipedia.org/wiki/Вторая"},
            "1":{"pageid":1,"index":1,"title":"Первая статья","extract":"Описание первой","fullurl":"https://ru.wikipedia.org/wiki/Первая"},
            "3":{"pageid":3,"index":3,"title":"Пустая статья","extract":""}
          }}
        }"""
        val articles = processor.parseArticles(payload)
        assertEquals(2, articles.size)
        assertEquals("Первая статья", articles[0].title)
        assertEquals("Вторая статья", articles[1].title)
        assertTrue(articles.all { it.url.startsWith("https://ru.wikipedia.org/") })
    }

    @Test
    fun searchUrlKeepsUserQueryAsAnEncodedParameterOnFixedHttpsHost() {
        val uri = java.net.URI(processor.buildSearchUrl("коты & dogs"))
        assertEquals("https", uri.scheme)
        assertEquals("ru.wikipedia.org", uri.host)
        assertEquals("/w/api.php", uri.path)
        val parameters = uri.rawQuery.split("&").associate { pair ->
            val parts = pair.split("=", limit = 2)
            java.net.URLDecoder.decode(parts[0], Charsets.UTF_8.name()) to
                java.net.URLDecoder.decode(parts.getOrElse(1) { "" }, Charsets.UTF_8.name())
        }
        assertEquals("коты & dogs", parameters["gsrsearch"])
        assertEquals("5", parameters["gsrlimit"])
    }

    @Test
    fun emptySearchResponseProducesNoArticles() {
        assertTrue(processor.parseArticles("""{"query":{"pages":{}}}""").isEmpty())
        assertTrue(processor.parseArticles("""{"batchcomplete":true}""").isEmpty())
    }

    @Test
    fun rejectsNonWikipediaResultUrlsAndBuildsSafeFallback() {
        val articles = processor.parseArticles(
            """{"query":{"pages":{"1":{"index":1,"title":"Тест","extract":"Текст","fullurl":"https://example.com/evil"}}}}"""
        )
        assertEquals(1, articles.size)
        assertEquals("https://ru.wikipedia.org/wiki/%D0%A2%D0%B5%D1%81%D1%82", articles.single().url)
    }

    @Test
    fun repeatedEvidenceSentencesRequireDistinctHostsAndPreserveProvenance() {
        val repeated = "This carefully documented sentence describes the same important research finding across sources."
        val pages = listOf(
            ResearchPageSource("First", "https://www.example.com/a", "$repeated A unique sentence."),
            ResearchPageSource("Mirror", "https://example.com/b", repeated),
            ResearchPageSource("Second host", "https://research.example.org/paper", repeated)
        )
        val matches = findRepeatedEvidenceSentences(pages)
        assertEquals(1, matches.size)
        assertEquals(repeated, matches.single().sentence)
        assertEquals(listOf("First", "Second host"), matches.single().sources.map { it.title })
        assertEquals(2, matches.single().sources.size)
    }

    @Test
    fun ignoresShortSentencesAndDoesNotInventSemanticAgreement() {
        val pages = listOf(
            ResearchPageSource("First", "https://a.example/1", "Short text."),
            ResearchPageSource("Second", "https://b.example/2", "Short text.")
        )
        assertTrue(findRepeatedEvidenceSentences(pages).isEmpty())
    }

    @Test
    fun sourceFailureIsCapturedSoOtherProvidersCanContinue() {
        val result = runResearchSource<String> { throw IllegalStateException("provider offline") }
        assertTrue(result.isFailure)
        assertEquals("provider offline", result.exceptionOrNull()?.message)
    }

    @Test
    fun sourceExecutionDoesNotSwallowCoroutineCancellation() {
        val cancelled = kotlinx.coroutines.CancellationException("task cancelled")
        val thrown = runCatching {
            runResearchSource<String> { throw cancelled }
        }.exceptionOrNull()
        assertTrue(thrown === cancelled)
    }

}
