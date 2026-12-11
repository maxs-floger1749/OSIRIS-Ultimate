package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BingRssSearchClientTest {
    private val client = BingRssSearchClient()

    @Test
    fun buildsEncodedUrlForFixedHttpsHost() {
        val url = client.buildSearchUrl("OSIRIS research & Android")
        assertTrue(url.startsWith("https://www.bing.com/search?format=rss&count=5&q="))
        assertTrue(url.contains("OSIRIS+research+%26+Android"))
        assertTrue(!url.contains("http://"))
    }

    @Test
    fun parsesSearchResultsAndRemovesHtmlFromSnippets() {
        val xml = """
            <rss version="2.0"><channel>
              <item><title>Android WorkManager</title><link>https://developer.android.com/topic/libraries/architecture/workmanager</link><description><![CDATA[Background <b>work</b> scheduling]]></description></item>
              <item><title>Kotlin coroutines</title><link>https://kotlinlang.org/docs/coroutines-overview.html</link><description>Structured concurrency</description></item>
            </channel></rss>
        """.trimIndent()
        val results = client.parseResults(xml)
        assertEquals(2, results.size)
        assertEquals("Android WorkManager", results[0].title)
        assertEquals("Background work scheduling", results[0].snippet)
        assertEquals("developer.android.com", results[0].domain)
    }

    @Test
    fun rejectsUnsafeLinksAndDuplicateResults() {
        val xml = """
            <rss><channel>
              <item><title>HTTP result</title><link>http://example.com/a</link><description>unsafe</description></item>
              <item><title>First</title><link>https://example.com/a</link><description>ok</description></item>
              <item><title>Duplicate</title><link>https://example.com/a</link><description>duplicate</description></item>
              <item><title>Credentials</title><link>https://user:pass@example.com/a</link><description>unsafe</description></item>
            </channel></rss>
        """.trimIndent()
        val results = client.parseResults(xml)
        assertEquals(1, results.size)
        assertEquals("First", results.single().title)
    }

    @Test
    fun capsResultCountAtFive() {
        val items = (1..7).joinToString("") { index ->
            "<item><title>Result $index</title><link>https://example.com/$index</link><description>Snippet</description></item>"
        }
        assertEquals(5, client.parseResults("<rss><channel>$items</channel></rss>").size)
    }

    @Test
    fun selectsAtMostOnePagePerNormalizedHost() {
        val items = listOf(
            BingSearchItem("First", "https://www.example.com/a", "", "www.example.com"),
            BingSearchItem("Second", "https://example.com/b", "", "example.com"),
            BingSearchItem("Third", "https://news.example.org/c", "", "news.example.org")
        )
        val selected = selectDistinctWebHosts(items, 2)
        assertEquals(listOf("First", "Third"), selected.map { it.title })
        assertEquals(1, selectDistinctWebHosts(items, 1).size)
        assertTrue(selectDistinctWebHosts(items, 0).isEmpty())
    }

    @Test
    fun rejectsDocumentTypeDeclarationsAndExternalEntities() {
        val xml = """<!DOCTYPE rss [<!ENTITY x SYSTEM "file:///etc/passwd">]><rss><channel><item><title>&x;</title><link>https://example.com</link></item></channel></rss>"""
        assertTrue(runCatching { client.parseResults(xml) }.isFailure)
    }
}
