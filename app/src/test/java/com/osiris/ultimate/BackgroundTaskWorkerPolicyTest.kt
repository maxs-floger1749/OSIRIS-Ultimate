package com.osiris.ultimate

import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundTaskWorkerPolicyTest {
    @Test
    fun missingProcessorFailureIsRecordedWhenStoreWriteSucceeds() = withDirectory { dir ->
        val store = BackgroundTaskStore(dir)
        val task = store.create("No processor", "Do not execute", "No external access")
        store.transition(task.id, BackgroundTaskStore.Status.RUNNING)

        val result = recordTaskFailure {
            store.failIfRunning(task.id, "Execution engine unavailable", "Processor missing")
        }

        assertEquals(TaskFailureWriteResult.RECORDED, result)
        assertEquals(BackgroundTaskStore.Status.FAILED, store.get(task.id)?.status)
    }

    @Test
    fun missingProcessorFailureRetriesWhenStoreWriteThrowsIo() {
        val result = recordTaskFailure {
            throw IOException("Simulated storage failure")
        }

        assertEquals(TaskFailureWriteResult.RETRY, result)
    }

    @Test
    fun missingProcessorFailureDoesNotOverwriteTaskThatStoppedRunning() = withDirectory { dir ->
        val store = BackgroundTaskStore(dir)
        val task = store.create("Paused", "Do not execute", "No external access")
        store.transition(task.id, BackgroundTaskStore.Status.PAUSED)

        val result = recordTaskFailure {
            store.failIfRunning(task.id, "Execution engine unavailable", "Processor missing")
        }

        assertEquals(TaskFailureWriteResult.NO_LONGER_RUNNING, result)
        assertEquals(BackgroundTaskStore.Status.PAUSED, store.get(task.id)?.status)
    }

    private inline fun withDirectory(block: (java.io.File) -> Unit) {
        val dir = Files.createTempDirectory("osiris-worker-policy").toFile()
        try { block(dir) } finally { dir.deleteRecursively() }
    }
}
