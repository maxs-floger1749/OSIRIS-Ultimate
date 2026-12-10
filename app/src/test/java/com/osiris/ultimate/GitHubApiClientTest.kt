package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayInputStream
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubApiClientTest {
    @Test fun verifiesTokenAgainstAuthenticatedUserEndpoint() {
        var requested = ""
        var suppliedToken: String? = null
        val client = GitHubApiClient(
            transport = GitHubHttpTransport { url, token ->
                requested = url
                suppliedToken = token
                """{"login":"octocat"}"""
            },
            apiBase = "https://example.test"
        )
        assertEquals("octocat", client.verifyToken("synthetic-test-token"))
        assertEquals("https://example.test/user", requested)
        assertEquals("synthetic-test-token", suppliedToken)
    }

    @Test fun listsRepositoriesUsingAuthenticatedReadOnlyEndpoint() {
        var requested = ""
        var suppliedToken: String? = null
        val client = GitHubApiClient(
            transport = GitHubHttpTransport { url, token ->
                requested = url
                suppliedToken = token
                """[{"full_name":"octo/project","private":false,"default_branch":"main"}]"""
            },
            tokenProvider = { "test-token" },
            apiBase = "https://example.test"
        )
        val repos = client.listRepositories()
        assertEquals("https://example.test/user/repos?per_page=100&sort=updated&page=1", requested)
        assertEquals("test-token", suppliedToken)
        assertEquals("octo/project", repos.single().fullName)
        assertEquals("main", repos.single().defaultBranch)
    }

    @Test fun paginatesRepositoryListAndStopsOnShortPage() {
        val requested = mutableListOf<String>()
        val client = GitHubApiClient(
            transport = GitHubHttpTransport { url, token ->
                assertEquals("pagination-test-token", token)
                requested += url
                if (url.endsWith("page=1")) {
                    "[" + (1..100).joinToString(",") { index ->
                        org.json.JSONObject().put("full_name", "octo/repo$index").put("private", false).put("default_branch", "main").toString()
                    } + "]"
                } else """[{"full_name":"octo/last","private":true,"default_branch":"stable"}]"""
            },
            tokenProvider = { "pagination-test-token" },
            apiBase = "https://example.test"
        )
        val repositories = client.listRepositories()
        assertEquals(2, requested.size)
        assertTrue(requested[0].endsWith("page=1"))
        assertTrue(requested[1].endsWith("page=2"))
        assertEquals(101, repositories.size)
        assertEquals("octo/last", repositories.last().fullName)
    }

    @Test fun requiresTokenToListPersonalRepositories() {
        val client = GitHubApiClient(
            transport = GitHubHttpTransport { _, _ -> throw AssertionError("Network must not be called") },
            tokenProvider = { null },
            apiBase = "https://example.test"
        )
        try {
            client.listRepositories()
            throw AssertionError("Expected authentication requirement")
        } catch (_: IllegalArgumentException) {
            // Expected: /user/repos is an authenticated endpoint.
        }
    }

    @Test fun treeResolvesBranchToTreeShaBeforeFetchingRecursiveTree() {
        val urls = mutableListOf<String>()
        val client = GitHubApiClient(
            transport = GitHubHttpTransport { url, _ ->
                urls += url
                when {
                    url.endsWith("/repos/octo/project") -> """{"default_branch":"main"}"""
                    url.contains("/branches/feature%2Fdemo") -> """{"commit":{"commit":{"tree":{"sha":"tree-sha-123"}}}}"""
                    else -> """{"truncated":false,"tree":[{"path":"app/src/Main.kt","type":"blob","size":12}]}"""
                }
            },
            apiBase = "https://example.test"
        )
        val entries = client.listTree("octo", "project", "feature/demo")
        assertTrue(urls.any { it.contains("/branches/feature%2Fdemo") })
        assertTrue(urls.last().contains("/git/trees/tree-sha-123?recursive=1"))
        assertEquals("app/src/Main.kt", entries.single().path)
    }

    @Test fun rejectsTruncatedTrees() {
        val client = GitHubApiClient(
            transport = GitHubHttpTransport { url, _ ->
                when {
                    url.endsWith("/repos/octo/project") -> """{"default_branch":"main"}"""
                    url.contains("/branches/main") -> """{"commit":{"commit":{"tree":{"sha":"tree-sha"}}}}"""
                    else -> """{"truncated":true,"tree":[]}"""
                }
            },
            apiBase = "https://example.test"
        )
        try {
            client.listTree("octo", "project")
            throw AssertionError("Expected truncated tree to be rejected")
        } catch (_: GitHubApiException) {
            // Expected: incomplete repository trees are never presented as complete.
        }
    }

    @Test fun rejectsTraversalBeforeMakingRequest() {
        var called = false
        val client = GitHubApiClient(
            transport = GitHubHttpTransport { _, _ -> called = true; "{}" },
            apiBase = "https://example.test"
        )
        try {
            client.readFile("octo", "project", "../secrets")
            throw AssertionError("Expected path validation to fail")
        } catch (_: IllegalArgumentException) {
            assertEquals(false, called)
        }
    }

    @Test fun refusesHttpRedirectsWithoutFollowingThem() {
        lateinit var connection: RedirectConnection
        val transport = UrlConnectionGitHubTransport { url ->
            RedirectConnection(url).also { connection = it }
        }
        try {
            transport.get("https://example.test/user", "synthetic-token")
            throw AssertionError("Expected redirect to be rejected")
        } catch (error: GitHubApiException) {
            assertTrue(error.message.orEmpty().contains("перенаправление"))
        }
        assertFalse(connection.instanceFollowRedirects)
        assertEquals("Bearer synthetic-token", connection.getRequestProperty("Authorization"))
        assertTrue(connection.disconnected)
    }

    @Test fun rejectsFileContentWithMalformedUtf8() {
        try {
            decodeUtf8Strict(byteArrayOf(0xC3.toByte(), 0x28))
            throw AssertionError("Expected malformed UTF-8 to be rejected")
        } catch (error: GitHubApiException) {
            assertTrue(error.message.orEmpty().contains("UTF-8"))
        }
    }

    @Test fun rejectsMalformedUtf8InApiResponseAndDisconnects() {
        lateinit var connection: PayloadConnection
        val transport = UrlConnectionGitHubTransport { url ->
            PayloadConnection(url, byteArrayOf(0xC3.toByte(), 0x28)).also { connection = it }
        }
        try {
            transport.get("https://example.test/user", null)
            throw AssertionError("Expected malformed API response to be rejected")
        } catch (error: GitHubApiException) {
            assertTrue(error.message.orEmpty().contains("UTF-8"))
        }
        assertTrue(connection.disconnected)
    }

    private class RedirectConnection(url: URL) : HttpURLConnection(url) {
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = HTTP_MOVED_TEMP
    }

    @Test fun responseBodyLimitDisconnectsOversizedConnection() {
        lateinit var connection: PayloadConnection
        val transport = UrlConnectionGitHubTransport { url ->
            PayloadConnection(url, ByteArray(GitHubApiClientTransportLimit.bytes + 1) { 65 })
                .also { connection = it }
        }
        try {
            transport.get("https://example.test/user", null)
            throw AssertionError("Expected oversized response to be rejected")
        } catch (error: GitHubApiException) {
            assertTrue(error.message.orEmpty().contains("2 МиБ"))
        }
        assertTrue(connection.disconnected)
    }

    private object GitHubApiClientTransportLimit {
        const val bytes = 2 * 1024 * 1024
    }

    private class PayloadConnection(url: URL, payload: ByteArray) : HttpURLConnection(url) {
        private val body = ByteArrayInputStream(payload)
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = HTTP_OK
        override fun getInputStream() = body
    }

}
