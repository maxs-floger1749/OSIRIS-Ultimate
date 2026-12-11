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
    fun rejectsDocumentTypeDeclarationsAndExternalEntities() {
        val xml = """<!DOCTYPE rss [<!ENTITY x SYSTEM "file:///etc/passwd">]><rss><channel><item><title>&x;</title><link>https://example.com</link></item></channel></rss>"""
        assertTrue(runCatching { client.parseResults(xml) }.isFailure)
    }
}


### 2026-12-12 — Diversify bounded web-page extraction by hostname

- Pre-work check: reread the engineering log, reviewed the Bing result parser, research processor, and existing tests; verified branch head `08effbbd28dda219b5266bf606b35893b936ef36`, PR head alignment, and unchanged main before patching. Confirmed page extraction previously took the first two results even when both belonged to the same host.
- Change: select at most one page per normalized hostname (case-insensitive; `www.` prefix normalized) before applying the existing two-page extraction cap. This makes the limited fetch budget less likely to be spent on duplicate pages from one host.
- Transparency: research output now explicitly says distinct hosts do not prove editorial independence and that automated factual claim verification is not yet performed. Crossref/OpenAlex metadata overlap remains bibliographic metadata, not independent evidence of a paper's conclusions.
- Files: `app/src/main/java/com/osiris/ultimate/BingRssSearchClient.kt`, `app/src/main/java/com/osiris/ultimate/WikipediaResearchProcessor.kt`, `app/src/test/java/com/osiris/ultimate/BingRssSearchClientTest.kt`, `docs/engineering-log/WORK_LOG.md`.
- Tests: added cases for www/non-www normalization, separate host retention, and zero/one limits. Source-anchor checks passed; Android CI is required to establish compilation, tests, lint, and emulator compatibility.
- Regression guard: retain the one-host-per-fetch rule and do not describe host diversity or matching catalogue records as factual corroboration.
- Remaining risk: hostname diversity is only a coarse source-diversity measure; subdomains and syndication networks can still share ownership/content. Claim-level evidence mapping and independent corroboration remain future work.


### 2026-12-12 — Add exact-overlap evidence signals to web research

- Pre-work check: reread the engineering log and inspected the current research processor, extracted-page model, and research tests. Verified branch head `0e44985b810aef2caf7210fc2d5d92514a6eef13`, PR head alignment, and unchanged main before editing. Confirmed no claim extraction, evidence mapping, or cross-page comparison existed.
- Change: added a deterministic, bounded exact-sentence overlap detector for successfully fetched web pages. It reports repeated sentences only when present on at least two normalized hostnames, keeps title and source URL provenance, ignores short text, deduplicates repeats within a page, and caps displayed matches.
- Interpretation guard: output explicitly labels overlap as a possible shared-text/syndication signal, not factual confirmation. It does not infer semantic equivalence, source independence, or truth. Lack of exact overlap does not imply independent reporting.
- Files: `app/src/main/java/com/osiris/ultimate/ResearchEvidenceSignals.kt` (new), `app/src/main/java/com/osiris/ultimate/WikipediaResearchProcessor.kt`, `app/src/test/java/com/osiris/ultimate/WikipediaResearchProcessorTest.kt`, `docs/engineering-log/WORK_LOG.md`.
- Tests: added coverage for cross-host repetition, www normalization, provenance retention, same-host mirrors, and short-text rejection. Source construction checks passed; Android CI is still required for compilation and runtime verification.
- Regression guard: never label repeated text as corroboration; it may indicate copied/syndicated material. Keep source URLs attached to every reported match.
- Remaining risk: exact text matching misses paraphrases, translations, and semantic agreement; it is a limited provenance diagnostic, not claim-level fact checking.


- Follow-up correction before CI completion: source inspection found over-escaped Kotlin regex/newline literals in the new overlap-signal implementation. Corrected the literals so sentence splitting uses whitespace/newline boundaries and report output uses real line breaks. This is a source-generation escaping correction; rerun Android CI is the verification gate.

- Additional source hygiene: explicitly labelled the nested sentence loop so its early return cannot be confused with the enclosing page loop by Kotlin's lambda-label resolution.
