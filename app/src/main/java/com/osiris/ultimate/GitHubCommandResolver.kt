package com.osiris.ultimate

internal sealed class GitHubCommand {
    object Status : GitHubCommand()
    object Connect : GitHubCommand()
    object Disconnect : GitHubCommand()
    object Repositories : GitHubCommand()
    data class Tree(val owner: String, val repo: String, val branch: String?) : GitHubCommand()
    data class File(val owner: String, val repo: String, val path: String, val branch: String?) : GitHubCommand()
}

internal object GitHubCommandResolver {
    private val credentialPattern = Regex("(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|(?<![A-Za-z0-9])[a-fA-F0-9]{40}(?![A-Za-z0-9]))")

    /** Prevent accidental token submission into the persistent chat transcript. */
    fun containsCredential(input: String): Boolean = credentialPattern.containsMatchIn(input)

    fun resolve(input: String): GitHubCommand? {
        val text = input.trim()
        return when {
            text.equals("/github status", true) || text.equals("github статус", true) -> GitHubCommand.Status
            text.equals("/github connect", true) || text.equals("github подключить", true) -> GitHubCommand.Connect
            text.equals("/github disconnect", true) || text.equals("github отключить", true) -> GitHubCommand.Disconnect
            text.equals("/github repos", true) || text.equals("github репозитории", true) -> GitHubCommand.Repositories
            else -> resolveRepositoryCommand(text)
        }
    }

    private fun resolveRepositoryCommand(text: String): GitHubCommand? {
        val tree = Regex("^/github\\s+tree\\s+([A-Za-z0-9-]{1,39})/([A-Za-z0-9_.-]{1,100})(?:\\s+([^\\s]+))?$", RegexOption.IGNORE_CASE).matchEntire(text)
        if (tree != null) return GitHubCommand.Tree(tree.groupValues[1], tree.groupValues[2], tree.groupValues[3].ifBlank { null })
        val file = Regex("^/github\\s+file\\s+([A-Za-z0-9-]{1,39})/([A-Za-z0-9_.-]{1,100})/(.{1,500})$", RegexOption.IGNORE_CASE).matchEntire(text)
            ?: return null
        val path = file.groupValues[3]
        if (path.startsWith("/") || path.split('/').any { it.isBlank() || it == ".." } || path.any(Char::isISOControl)) return null
        return GitHubCommand.File(file.groupValues[1], file.groupValues[2], path, null)
    }
}
