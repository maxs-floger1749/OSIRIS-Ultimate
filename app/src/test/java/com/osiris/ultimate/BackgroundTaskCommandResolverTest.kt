package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackgroundTaskCommandResolverTest {
    @Test
    fun resolvesExplicitResearchAndTaskListCommands() {
        assertEquals(
            BackgroundTaskCommand.Research("история искусственного интеллекта"),
            BackgroundTaskCommandResolver.resolve("Исследуй: история искусственного интеллекта")
        )
        assertEquals(
            BackgroundTaskCommand.Research("Android WorkManager"),
            BackgroundTaskCommandResolver.resolve("/research Android WorkManager")
        )
        assertEquals(BackgroundTaskCommand.ListTasks, BackgroundTaskCommandResolver.resolve("ЗАДАЧИ"))
    }

    @Test
    fun resolvesTaskControlCommands() {
        val id = "a1b2c3d4"
        assertEquals(BackgroundTaskCommand.Pause(id), BackgroundTaskCommandResolver.resolve("пауза задача $id"))
        assertEquals(BackgroundTaskCommand.Resume(id), BackgroundTaskCommandResolver.resolve("/resume-task $id"))
        assertEquals(BackgroundTaskCommand.Cancel(id), BackgroundTaskCommandResolver.resolve("отмени задачу $id"))
        assertEquals(BackgroundTaskCommand.Delete(id), BackgroundTaskCommandResolver.resolve("/delete-task $id"))
    }

    @Test
    fun taskControlCommandsAreCaseInsensitive() {
        val id = "a1b2c3d4"
        assertEquals(BackgroundTaskCommand.Pause(id), BackgroundTaskCommandResolver.resolve("/PAUSE-TASK $id"))
        assertEquals(BackgroundTaskCommand.Resume(id), BackgroundTaskCommandResolver.resolve("/RESUME-TASK $id"))
        assertEquals(BackgroundTaskCommand.Cancel(id), BackgroundTaskCommandResolver.resolve("/CANCEL-TASK $id"))
        assertEquals(BackgroundTaskCommand.Delete(id), BackgroundTaskCommandResolver.resolve("/DELETE-TASK $id"))
    }

    @Test
    fun rejectsAmbiguousOrUnsafeCommands() {
        assertNull(BackgroundTaskCommandResolver.resolve("исследуй"))
        assertNull(BackgroundTaskCommandResolver.resolve("исследуй: "))
        assertNull(BackgroundTaskCommandResolver.resolve("задача"))
        assertNull(BackgroundTaskCommandResolver.resolve("/pause-task nope"))
        assertNull(BackgroundTaskCommandResolver.resolve("/cancel-task 1234"))
    }

    @Test
    fun resolvesTaskDetailsAndHelpCommands() {
        val id = "a1b2c3d4-1234"
        assertEquals(BackgroundTaskCommand.Details(id), BackgroundTaskCommandResolver.resolve("покажи задачу $id"))
        assertEquals(BackgroundTaskCommand.Details(id), BackgroundTaskCommandResolver.resolve("/task $id"))
        assertEquals(BackgroundTaskCommand.Help, BackgroundTaskCommandResolver.resolve("ПОМОЩЬ"))
        assertEquals(BackgroundTaskCommand.Help, BackgroundTaskCommandResolver.resolve("/help"))
    }

    @Test
    fun rejectsMalformedTaskDetailsCommands() {
        assertNull(BackgroundTaskCommandResolver.resolve("покажи задачу nope"))
        assertNull(BackgroundTaskCommandResolver.resolve("/task 1234"))
    }

    @Test
    fun rejectsOversizedAndControlCharacterResearchQueries() {
        assertNull(BackgroundTaskCommandResolver.resolve("исследуй: " + "x".repeat(301)))
        assertNull(BackgroundTaskCommandResolver.resolve("исследуй: первая\nвторая"))
    }
}
