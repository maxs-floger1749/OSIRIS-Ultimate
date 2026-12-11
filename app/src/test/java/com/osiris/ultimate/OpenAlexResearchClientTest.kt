package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAlexResearchClientTest {
    private val client = OpenAlexResearchClient()

    @Test
    fun searchUrlUsesFixedHttpsHostAndEncodesQuery() {
        val uri = java.net.URI(client.buildSearchUrl("climate change & health"))
        assertEquals("https", uri.scheme)
        assertEquals("api.openalex.org", uri.host)
        assertEquals("/works", uri.path)
        assertTrue(uri.rawQuery.contains("search=climate+change+%26+health"))
        assertTrue(uri.rawQuery.contains("per-page=5"))
    }

    @Test
    fun parsesMetadataAndReconstructsAbstractByWordPositions() {
        val payload = """{
          "results":[{
            "id":"https://openalex.org/W1234567890",
            "doi":"https://doi.org/10.1234/example.paper",
            "title":"A useful research result",
            "publication_year":2023,
            "authorships":[
              {"author":{"display_name":"Ada Lovelace"}},
              {"author":{"display_name":"Alan Turing"}}
            ],
            "primary_location":{
              "landing_page_url":"https://example.org/paper",
              "source":{"display_name":"Example Journal"}
            },
            "abstract_inverted_index":{"tested":[3],"carefully":[2],"was":[1],"This":[0]}
          }]
        }"""
        val work = client.parseWorks(payload).single()
        assertEquals("A useful research result", work.title)
        assertEquals("2023", work.year)
        assertEquals(listOf("Ada Lovelace", "Alan Turing"), work.authors)
        assertEquals("Example Journal", work.source)
        assertEquals("This was carefully tested", work.abstractText)
        assertEquals("https://example.org/paper", work.url)
        assertEquals("10.1234/example.paper", work.doi)
    }

    @Test
    fun rejectsUnsafeIdsAndFallsBackFromNonHttpsLandingPages() {
        val invalidId = client.parseWorks("""{
          "results":[{
            "id":"https://attacker.example/W123",
            "title":"Untrusted title"
          }]
        }""")
        assertTrue(invalidId.isEmpty())

        val unsafeLanding = client.parseWorks("""{
          "results":[{
            "id":"https://openalex.org/W1234567890",
            "title":"Valid record",
            "doi":"https://doi.org/10.1234/valid",
            "primary_location":{"landing_page_url":"http://127.0.0.1/admin"}
          }]
        }""").single()
        assertEquals("https://doi.org/10.1234/valid", unsafeLanding.url)
    }

    @Test
    fun crossrefDeduplicationKeepsNewAndNoDoiOpenAlexRecords() {
        val duplicate = OpenAlexWork(
            title = "Already in Crossref", url = "https://doi.org/10.1234/known",
            doi = "10.1234/KNOWN", year = "2024", authors = emptyList(),
            source = null, abstractText = ""
        )
        val additional = OpenAlexWork(
            title = "New OpenAlex record", url = "https://doi.org/10.1234/new",
            doi = "10.1234/new", year = "2023", authors = emptyList(),
            source = null, abstractText = ""
        )
        val withoutDoi = OpenAlexWork(
            title = "Record without DOI", url = "https://openalex.org/W456",
            doi = null, year = "2022", authors = emptyList(),
            source = null, abstractText = ""
        )

        val result = excludeCrossrefDuplicates(
            listOf(duplicate, additional, withoutDoi),
            setOf("10.1234/known")
        )

        assertEquals(listOf("New OpenAlex record", "Record without DOI"), result.map { it.title })
    }

    @Test
    fun crossrefDeduplicationIsCaseInsensitive() {
        val work = OpenAlexWork(
            title = "Duplicate", url = "https://doi.org/10.1234/example",
            doi = "10.1234/Example", year = null, authors = emptyList(),
            source = null, abstractText = ""
        )
        assertTrue(excludeCrossrefDuplicates(listOf(work), setOf("10.1234/example")).isEmpty())
    }

    @Test
    fun missingResultsProduceAnEmptyList() {
        assertTrue(client.parseWorks("""{"meta":{"count":0}}""").isEmpty())
    }
}
