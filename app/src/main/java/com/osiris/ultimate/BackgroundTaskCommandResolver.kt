package com.osiris.ultimate

import java.util.Locale

/** Explicit chat commands for bounded background research and task control. */
internal sealed class BackgroundTaskCommand {
    data class Research(val query: String) : BackgroundTaskCommand()
    object ListTasks : BackgroundTaskCommand()
    data class Pause(val idPrefix: String) : BackgroundTaskCommand()
    data class Resume(val idPrefix: String) : BackgroundTaskCommand()
    data class Cancel(val idPrefix: String) : BackgroundTaskCommand()
    data class Delete(val idPrefix: String) : BackgroundTaskCommand()
    data class Details(val idPrefix: String) : BackgroundTaskCommand()
    object Help : BackgroundTaskCommand()
}

internal object BackgroundTaskCommandResolver {
    const val MAX_QUERY_CHARS = 300
    private val researchPrefixes = listOf("исследуй википедию: ", "исследуй: ", "/research ")
    private val taskIdPattern = Regex("^[a-fA-F0-9-]{8,36}$")

    fun resolve(input: String): BackgroundTaskCommand? {
        val text = input.trim()
        val lower = text.lowercase(Locale.ROOT)
        if (lower == "задачи" || lower == "/tasks") return BackgroundTaskCommand.ListTasks
        if (lower == "помощь" || lower == "/help") return BackgroundTaskCommand.Help
        val details = Regex("^(покажи задачу|/task)\\s+([a-fA-F0-9-]{8,36})$", RegexOption.IGNORE_CASE).matchEntire(text)
        if (details != null) return BackgroundTaskCommand.Details(details.groupValues[2])

        val researchPrefix = researchPrefixes.firstOrNull(lower::startsWith)
        if (researchPrefix != null) {
            val query = text.drop(researchPrefix.length).trim()
            if (query.isBlank() || query.length > MAX_QUERY_CHARS || query.any(Char::isISOControl)) return null
            return BackgroundTaskCommand.Research(query)
        }

        val control = Regex("^(пауза задача|продолжи задачу|отмени задачу|удали задачу|/pause-task|/resume-task|/cancel-task|/delete-task)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(text) ?: return null
        val id = control.groupValues[2].trim()
        if (!taskIdPattern.matches(id)) return null
        return when (control.groupValues[1].lowercase(Locale.ROOT)) {
            "пауза задача", "/pause-task" -> BackgroundTaskCommand.Pause(id)
            "продолжи задачу", "/resume-task" -> BackgroundTaskCommand.Resume(id)
            "отмени задачу", "/cancel-task" -> BackgroundTaskCommand.Cancel(id)
            "удали задачу", "/delete-task" -> BackgroundTaskCommand.Delete(id)
            else -> null
        }
    }
}
