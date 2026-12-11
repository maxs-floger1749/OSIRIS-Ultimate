package com.osiris.ultimate

import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress

class SafeWebPageFetcherTest {
    private val fetcher = SafeWebPageFetcher(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            listOf(InetAddress.getByName(hostname))
    })

    @Test
    fun acceptsOnlyHttpsStandardPortAndDomainNames() {
        assertEquals("https://example.com/", fetcher.validateUrl("https://example.com").toString())
        listOf(
            "http://example.com",
            "https://example.com:8443/path",
            "https://user:pass@example.com",
            "https://127.0.0.1/",
            "https://[::1]/",
            "https://localhost/",
            "https://printer.local/"
        ).forEach { candidate ->
            try {
                fetcher.validateUrl(candidate)
                fail("Expected URL rejection: $candidate")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
    }

    @Test
    fun rejectsPrivateReservedAndSpecialPurposeIpv4Addresses() {
        listOf(
            "0.0.0.1", "10.0.0.1", "100.64.0.1", "127.0.0.1",
            "169.254.1.1", "172.16.0.1", "192.168.1.1", "192.0.0.8",
            "192.0.2.1", "198.18.0.1", "198.51.100.1", "203.0.113.1",
            "224.0.0.1", "240.0.0.1"
        ).forEach { value ->
            assertFalse("$value must not be public", SafeWebPageFetcher.isPublicAddress(InetAddress.getByName(value)))
        }
        assertTrue(SafeWebPageFetcher.isPublicAddress(InetAddress.getByName("1.1.1.1")))
        assertTrue(SafeWebPageFetcher.isPublicAddress(InetAddress.getByName("8.8.8.8")))
    }

    @Test
    fun rejectsNonGlobalIpv6AndAcceptsGlobalUnicast() {
        listOf("::1", "fc00::1", "fe80::1", "2001:db8::1", "2001:0::1", "2001:10::1", "2001:20::1", "2002::1").forEach { value ->
            assertFalse("$value must not be public", SafeWebPageFetcher.isPublicAddress(InetAddress.getByName(value)))
        }
        assertTrue(SafeWebPageFetcher.isPublicAddress(InetAddress.getByName("2606:4700:4700::1111")))
    }

    @Test
    fun stripsExecutableAndNavigationMarkupAndKeepsSourceProvenance() {
        val html = """
            <html><head><title>Research page</title>
            <meta name="description" content="A useful summary">
            <link rel="canonical" href="https://example.com/article">
            <script>stealCookies()</script></head>
            <body><nav>Navigation menu</nav><main>
            <h1>Primary finding</h1><p>Evidence from the study.</p>
            <form>Ignore this form</form><iframe>Embedded content</iframe>
            </main><footer>Footer links</footer></body></html>
        """.trimIndent()
        val page = fetcher.extract(html, "https://example.com/article?source=search")
        assertEquals("Research page", page.title)
        assertEquals("https://example.com/article?source=search", page.sourceUrl)
        assertEquals("https://example.com/article", page.canonicalUrl)
        assertEquals("A useful summary", page.description)
        assertTrue(page.text.contains("Primary finding"))
        assertTrue(page.text.contains("Evidence from the study."))
        assertFalse(page.text.contains("stealCookies"))
        assertFalse(page.text.contains("Navigation menu"))
        assertFalse(page.text.contains("Ignore this form"))
        assertFalse(page.text.contains("Footer links"))
    }

    @Test
    fun doesNotAcceptCanonicalUrlOnAnotherHost() {
        val page = fetcher.extract(
            """<html><head><title>Page</title><link rel="canonical" href="https://attacker.example/"></head><body><main>Content</main></body></html>""",
            "https://example.com/page"
        )
        assertNull(page.canonicalUrl)
    }

    @Test
    fun limitsExtractedText() {
        val page = fetcher.extract(
            "<html><body><main>${"x".repeat(7_000)}</main></body></html>",
            "https://example.com/"
        )
        assertEquals(6_000, page.text.length)
    }

    @Test
    fun rejectsPrivateDnsAnswers() {
        val privateDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                listOf(InetAddress.getByName("192.168.1.2"))
        }
        val answers = privateDns.lookup("example.com")
        assertFalse(SafeWebPageFetcher.isPublicAddress(answers.single()))
        assertTrue(runCatching { SafeWebPageFetcher.validateDnsAnswers(answers) }.isFailure)
        assertTrue(runCatching {
            SafeWebPageFetcher.validateDnsAnswers(listOf(
                InetAddress.getByName("1.1.1.1"),
                InetAddress.getByName("10.0.0.1")
            ))
        }.isFailure)
        assertTrue(runCatching { SafeWebPageFetcher.validateDnsAnswers(emptyList()) }.isFailure)
    }
}
