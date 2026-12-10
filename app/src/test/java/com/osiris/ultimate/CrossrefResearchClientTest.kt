package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossrefResearchClientTest {
    private val client = CrossrefResearchClient()

    @Test
    fun parsesOnlyValidDoiRecordsAndBoundsTheNumberOfWorks() {
        val payload = """{
          "message":{"items":[
            {"DOI":"10.1234/valid.doi","title":["A scholarly title"],"author":[{"given":"Ada","family":"Lovelace"}],"publisher":"Example Press","published-print":{"date-parts":[[2022,4,1]]},"abstract":"<jats:p>Useful &amp; tested.</jats:p>"},
            {"DOI":"javascript:alert(1)","title":["Untrusted"]},
            {"DOI":"10.5678/second","title":["Second paper"]}
          ]}
        }"""
        val works = client.parseWorks(payload)
        assertEquals(2, works.size)
        assertEquals("https://doi.org/10.1234/valid.doi", works[0].url)
        assertEquals(listOf("Ada Lovelace"), works[0].authors)
        assertEquals("2022", works[0].year)
        assertEquals("Useful & tested.", works[0].abstractText)
    }

    @Test
    fun searchUrlUsesFixedHttpsCrossrefHostAndEncodesQuery() {
        val uri = java.net.URI(client.buildSearchUrl("climate change & health"))
        assertEquals("https", uri.scheme)
        assertEquals("api.crossref.org", uri.host)
        assertEquals("/works", uri.path)
        assertTrue(uri.rawQuery.contains("query.bibliographic=climate+change+%26+health"))
        assertTrue(uri.rawQuery.endsWith("rows=5"))
    }

    @Test
    fun missingItemsProduceAnEmptyResult() {
        assertTrue(client.parseWorks("""{"message":{"items":[]}}""").isEmpty())
        assertTrue(client.parseWorks("""{"status":"ok"}""").isEmpty())
    }
}
