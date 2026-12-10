package com.osiris.ultimate

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun conditionalTransitionsDoNotOverwriteAConcurrentTerminalState() = withDirectory { dir ->
        val store = BackgroundTaskStore(dir)
        val task = store.create("Concurrent completion", "Finish before pause", "Local only")
        store.transition(task.id, BackgroundTaskStore.Status.RUNNING)
        store.completeIfRunning(task.id)

        assertNull(
            store.transitionIfStatus(
                task.id,
                setOf(BackgroundTaskStore.Status.QUEUED, BackgroundTaskStore.Status.RUNNING),
                BackgroundTaskStore.Status.PAUSED
            )
        )
        assertNull(
            store.transitionIfStatus(
                task.id,
                setOf(BackgroundTaskStore.Status.QUEUED, BackgroundTaskStore.Status.RUNNING,
                    BackgroundTaskStore.Status.PAUSED, BackgroundTaskStore.Status.FAILED),
                BackgroundTaskStore.Status.CANCELLED
            )
        )
        assertEquals(BackgroundTaskStore.Status.COMPLETED, store.get(task.id)?.status)
    }

    @Test
    fun conditionalTransitionsApplyOnlyToExpectedStates() = withDirectory { dir ->
        val store = BackgroundTaskStore(dir)
        val task = store.create("Resume", "Resume only when paused", "Local only")
        assertNull(
            store.transitionIfStatus(
                task.id,
                setOf(BackgroundTaskStore.Status.FAILED),
                BackgroundTaskStore.Status.QUEUED
            )
        )
        assertEquals(BackgroundTaskStore.Status.QUEUED, store.get(task.id)?.status)
        store.transitionIfStatus(
            task.id,
            setOf(BackgroundTaskStore.Status.QUEUED),
            BackgroundTaskStore.Status.RUNNING
        )
        store.transitionIfStatus(
            task.id,
            setOf(BackgroundTaskStore.Status.RUNNING),
            BackgroundTaskStore.Status.PAUSED
        )
        val resumed = store.transitionIfStatus(
            task.id,
            setOf(BackgroundTaskStore.Status.PAUSED),
            BackgroundTaskStore.Status.QUEUED
        )
        assertEquals(BackgroundTaskStore.Status.QUEUED, resumed?.status)
        assertEquals(0, resumed?.retryCount)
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

    @Test
    fun backupIsRestoredWhenPrimaryFileIsMissing() = withDirectory { dir ->
        val store = BackgroundTaskStore(dir)
        val task = store.create("Recover", "Restore from backup", "Read only")
        val primary = File(dir, "background_tasks.json")
        assertTrue(primary.renameTo(File(dir, "background_tasks.json.bak")))

        val recovered = BackgroundTaskStore(dir).get(task.id)
        assertEquals(task.id, recovered?.id)
        assertTrue(primary.exists())
    }

    @Test
    fun validBackupRecoversCorruptPrimaryFile() = withDirectory { dir ->
        val store = BackgroundTaskStore(dir)
        val task = store.create("Recover", "Restore valid backup", "Read only")
        val primary = File(dir, "background_tasks.json")
        assertTrue(primary.copyTo(File(dir, "background_tasks.json.bak")).exists())
        primary.writeText("{broken-json")

        val recovered = BackgroundTaskStore(dir).get(task.id)
        assertEquals(task.id, recovered?.id)
        assertTrue(runCatching { BackgroundTaskStore(dir).list() }.isSuccess)
    }

    @Test
    fun semanticallyInvalidPrimaryIsRecoveredFromValidBackup() = withDirectory { dir ->
        val store = BackgroundTaskStore(dir)
        val task = store.create("Recover", "Restore semantically valid backup", "Read only")
        val primary = File(dir, "background_tasks.json")
        assertTrue(primary.copyTo(File(dir, "background_tasks.json.bak")).exists())
        primary.writeText(
            """[{"id":"duplicate","title":"Bad","goal":"Bad","permissionScope":"Read","status":"QUEUED","progress":140,"createdAtMillis":1,"updatedAtMillis":1}]"""
        )

        val recovered = BackgroundTaskStore(dir).get(task.id)
        assertEquals(task.id, recovered?.id)
        assertTrue(runCatching { BackgroundTaskStore(dir).list() }.isSuccess)
    }

    @Test
    fun runningOnlyMutationsDoNotOverwritePausedOrTerminalTasks() = withDirectory { dir ->
        val store = BackgroundTaskStore(dir)
        val paused = store.create("Paused", "Do not mutate", "No external calls")
        store.transition(paused.id, BackgroundTaskStore.Status.PAUSED)
        assertNull(store.failIfRunning(paused.id, "Failed", "Should not replace pause"))
        assertNull(store.completeIfRunning(paused.id))
        assertNull(store.requeueIfRunning(paused.id))
        assertEquals(BackgroundTaskStore.Status.PAUSED, store.get(paused.id)?.status)
    }

    @Test
    fun runningOnlyMutationsAtomicallySetExpectedStates() = withDirectory { dir ->
        val store = BackgroundTaskStore(dir)
        val completed = store.create("Complete", "Complete safely", "Local only")
        store.transition(completed.id, BackgroundTaskStore.Status.RUNNING)
        assertEquals(BackgroundTaskStore.Status.COMPLETED, store.completeIfRunning(completed.id)?.status)
        assertEquals(100, store.get(completed.id)?.progress)

        val failed = store.create("Fail", "Record failure", "Local only")
        store.transition(failed.id, BackgroundTaskStore.Status.RUNNING)
        assertEquals(BackgroundTaskStore.Status.FAILED, store.failIfRunning(failed.id, "Failed", "Reason")?.status)

        val retry = store.create("Retry", "Requeue safely", "Local only")
        store.transition(retry.id, BackgroundTaskStore.Status.RUNNING)
        assertEquals(BackgroundTaskStore.Status.QUEUED, store.requeueIfRunning(retry.id)?.status)
        assertEquals(1, store.get(retry.id)?.retryCount)
    }


    @Test
    fun terminalTasksCanBeDeletedButActiveTasksCannot() = withDirectory { dir ->
        val store = BackgroundTaskStore(dir)
        val active = store.create("Active", "Keep this task", "Local only")
        val completed = store.create("Completed", "Remove this task", "Local only")
        store.transition(active.id, BackgroundTaskStore.Status.RUNNING)
        store.transition(completed.id, BackgroundTaskStore.Status.RUNNING)
        store.transition(completed.id, BackgroundTaskStore.Status.COMPLETED)

        assertTrue(!store.deleteTerminal(active.id))
        assertTrue(store.deleteTerminal(completed.id))
        assertNull(store.get(completed.id))
        assertEquals(BackgroundTaskStore.Status.RUNNING, store.get(active.id)?.status)
    }

    private inline fun withDirectory(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("osiris-task-store").toFile()
        try { block(dir) } finally { dir.deleteRecursively() }
    }
}
