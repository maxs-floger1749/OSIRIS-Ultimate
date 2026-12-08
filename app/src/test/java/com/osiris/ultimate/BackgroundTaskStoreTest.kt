package com.osiris.ultimate

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundTaskStoreTest {
    @Test
    fun taskAndProgressSurviveStoreRecreation() = withDirectory { dir ->
        val store = BackgroundTaskStore(dir)
        val task = store.create("Audit Android", "Run tests and inspect failures", "Read repository; edit branch only")
        store.transition(task.id, BackgroundTaskStore.Status.RUNNING)
        store.updateProgress(task.id, 35, "Running unit tests", "Started")
        val restored = BackgroundTaskStore(dir).get(task.id)
        assertNotNull(restored)
        assertEquals(BackgroundTaskStore.Status.RUNNING, restored?.status)
        assertEquals(35, restored?.progress)
        assertEquals("Running unit tests", restored?.currentStep)
        assertEquals("Read repository; edit branch only", restored?.permissionScope)
    }

    @Test
    fun interruptedTasksAreRequeuedWithoutChangingPausedOrCompletedTasks() = withDirectory { dir ->
        val store = BackgroundTaskStore(dir)
        val running = store.create("Running", "Continue", "Local only")
        val paused = store.create("Paused", "Wait", "No external calls")
        val done = store.create("Done", "Finished", "Read only")
        store.transition(running.id, BackgroundTaskStore.Status.RUNNING)
        store.transition(paused.id, BackgroundTaskStore.Status.PAUSED)
        store.transition(done.id, BackgroundTaskStore.Status.RUNNING)
        store.transition(done.id, BackgroundTaskStore.Status.COMPLETED)
        val queued = store.recoverInterruptedTasks()
        assertEquals(BackgroundTaskStore.Status.QUEUED, store.get(running.id)?.status)
        assertEquals(BackgroundTaskStore.Status.PAUSED, store.get(paused.id)?.status)
        assertEquals(BackgroundTaskStore.Status.COMPLETED, store.get(done.id)?.status)
        assertTrue(queued.any { it.id == running.id })
        assertTrue(queued.none { it.id == paused.id || it.id == done.id })
    }

    @Test
    fun completedTasksCannotBeRestarted() = withDirectory { dir ->
        val store = BackgroundTaskStore(dir)
        val task = store.create("One shot", "Finish once", "No external side effects")
        store.transition(task.id, BackgroundTaskStore.Status.RUNNING)
        store.transition(task.id, BackgroundTaskStore.Status.COMPLETED)
        assertTrue(runCatching { store.transition(task.id, BackgroundTaskStore.Status.QUEUED) }.isFailure)
    }

    @Test
    fun permissionScopeIsRequired() = withDirectory { dir ->
        assertTrue(runCatching { BackgroundTaskStore(dir).create("Task", "Goal", " ") }.isFailure)
    }

    private inline fun withDirectory(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("osiris-task-store").toFile()
        try { block(dir) } finally { dir.deleteRecursively() }
    }
}
