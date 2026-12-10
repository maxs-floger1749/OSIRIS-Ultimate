package com.osiris.ultimate

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackgroundTaskSchedulerIntegrationTest {
    @Test
    fun schedulerPauseResumeAndCancelOperateOnUniqueWork() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as OsirisApplication
        val gates = Channel<CompletableDeferred<Unit>>(Channel.UNLIMITED)
        app.configureTaskProcessor(object : BackgroundTaskProcessor {
            override suspend fun execute(
                task: BackgroundTaskStore.Task,
                report: suspend (Int, String, String?) -> Unit
            ) {
                val gate = CompletableDeferred<Unit>()
                gates.send(gate)
                gate.await()
            }
        })

        val task = app.taskStore.create(
            "Scheduler integration",
            "Exercise WorkManager pause, resume, and cancel",
            "Test-only local execution"
        )
        val scheduler = BackgroundTaskScheduler(app)
        val workManager = WorkManager.getInstance(app)
        val uniqueName = "osiris-background-task-${task.id}"

        scheduler.enqueue(task.id)
        withTimeout(20_000) { gates.receive() }
        assertEquals(BackgroundTaskStore.Status.RUNNING, app.taskStore.get(task.id)?.status)

        // Resume immediately after pause. REPLACE must install a new request
        // even while the old worker is still processing its cancellation.
        scheduler.pause(task.id)
        assertEquals(BackgroundTaskStore.Status.PAUSED, app.taskStore.get(task.id)?.status)
        scheduler.resume(task.id)
        withTimeout(20_000) { gates.receive() }
        assertEquals(BackgroundTaskStore.Status.RUNNING, app.taskStore.get(task.id)?.status)

        scheduler.cancel(task.id)
        assertEquals(BackgroundTaskStore.Status.CANCELLED, app.taskStore.get(task.id)?.status)

        withTimeout(20_000) {
            while (true) {
                val infos = workManager.getWorkInfosForUniqueWork(uniqueName).get(5, TimeUnit.SECONDS)
                if (infos.isNotEmpty() && infos.all { it.state == WorkInfo.State.CANCELLED }) break
                kotlinx.coroutines.delay(100)
            }
        }
        assertTrue(
            workManager.getWorkInfosForUniqueWork(uniqueName).get(5, TimeUnit.SECONDS)
                .all { it.state == WorkInfo.State.CANCELLED }
        )
    }
}
