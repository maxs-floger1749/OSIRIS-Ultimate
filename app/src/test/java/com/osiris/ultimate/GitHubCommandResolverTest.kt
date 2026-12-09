package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubCommandResolverTest {
    @Test fun detectsCommonGitHubCredentialFormats() {
        assertEquals(true, GitHubCommandResolver.containsCredential("ghp_" + "a".repeat(36)))
        assertEquals(true, GitHubCommandResolver.containsCredential("github_pat_" + "a_b".repeat(20)))
        assertEquals(true, GitHubCommandResolver.containsCredential("a".repeat(40)))
        assertEquals(false, GitHubCommandResolver.containsCredential("обычное сообщение"))
    }

    @Test fun resolvesConnectionAndReadCommands() {
        assertEquals(GitHubCommand.Status, GitHubCommandResolver.resolve("/github status"))
        assertEquals(GitHubCommand.Connect, GitHubCommandResolver.resolve("/github connect"))
        assertEquals(GitHubCommand.Disconnect, GitHubCommandResolver.resolve("/github disconnect"))
        assertEquals(GitHubCommand.Repositories, GitHubCommandResolver.resolve("/github repos"))
        assertEquals(GitHubCommand.Tree("owner", "repo", "main"), GitHubCommandResolver.resolve("/github tree owner/repo main"))
        assertEquals(GitHubCommand.File("owner", "repo", "src/main.kt", null), GitHubCommandResolver.resolve("/github file owner/repo/src/main.kt"))
    }

    @Test fun rejectsUnsafeOrMalformedRepositoryPaths() {
        assertNull(GitHubCommandResolver.resolve("/github tree ../repo"))
        assertNull(GitHubCommandResolver.resolve("/github file owner/repo/../secret"))
        assertNull(GitHubCommandResolver.resolve("/github file owner/repo//secret"))
        assertNull(GitHubCommandResolver.resolve("/github file owner/repo/"))
        assertNull(GitHubCommandResolver.resolve("/github file owner/repo/" + "x".repeat(501)))
    }
}
