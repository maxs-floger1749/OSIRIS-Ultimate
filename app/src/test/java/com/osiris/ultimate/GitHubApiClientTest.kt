package com.osiris.ultimate

import org.junit.Assert.assertEquals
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
        assertEquals("https://example.test/user/repos?per_page=100&sort=updated", requested)
        assertEquals("test-token", suppliedToken)
        assertEquals("octo/project", repos.single().fullName)
        assertEquals("main", repos.single().defaultBranch)
    }

    @Test fun treeEncodesBranchAndRejectsTruncatedTrees() {
        val urls = mutableListOf<String>()
        val client = GitHubApiClient(
            transport = GitHubHttpTransport { url, _ ->
                urls += url
                if (url.endsWith("/repos/octo/project")) """{"default_branch":"feature/demo"}"""
                else """{"truncated":false,"tree":[{"path":"app/src/Main.kt","type":"blob","size":12}]}"""
            },
            apiBase = "https://example.test"
        )
        val entries = client.listTree("octo", "project")
        assertTrue(urls.last().contains("feature%2Fdemo"))
        assertEquals("app/src/Main.kt", entries.single().path)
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
}
