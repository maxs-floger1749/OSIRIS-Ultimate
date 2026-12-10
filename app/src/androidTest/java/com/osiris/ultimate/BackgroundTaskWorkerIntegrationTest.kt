package com.osiris.ultimate

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.workDataOf
import androidx.work.testing.TestListenableWorkerBuilder
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackgroundTaskWorkerIntegrationTest {
    private lateinit var app: OsirisApplication
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun resetTaskStore() {
        app = context.applicationContext as OsirisApplication
        listOf(
            "background_tasks.json",
            "background_tasks.json.tmp",
            "background_tasks.json.bak",
            "background_tasks.json.restore"
        ).forEach { File(context.filesDir, it).delete() }
    }

    @Test
    fun workerExecutesProcessorPersistsProgressAndCompletesTask() = runBlocking {
        var executed = false
        app.configureTaskProcessor(object : BackgroundTaskProcessor {
            override suspend fun execute(
                task: BackgroundTaskStore.Task,
                report: suspend (Int, String, String?) -> Unit
            ) {
                executed = true
                assertEquals(BackgroundTaskStore.Status.RUNNING, task.status)
                report(65, "Проверка результата", "Интеграционный тест выполнен")
            }
        })

        val task = app.taskStore.create("Worker integration", "Run fake processor", "Test-only local execution")
        val worker = TestListenableWorkerBuilder<BackgroundTaskWorker>(context)
            .setInputData(workDataOf(BackgroundTaskWorker.KEY_TASK_ID to task.id))
            .build()

        val result = worker.doWork()
        val saved = app.taskStore.get(task.id)

        assertEquals(ListenableWorker.Result.success().javaClass, result.javaClass)
        assertTrue(executed)
        assertEquals(BackgroundTaskStore.Status.COMPLETED, saved?.status)
        assertEquals(100, saved?.progress)
        assertEquals("Проверка результата", saved?.currentStep)
        assertEquals("Интеграционный тест выполнен", saved?.output)
    }

    @Test
    fun workerDoesNotExecutePausedTask() = runBlocking {
        var executed = false
        app.configureTaskProcessor(object : BackgroundTaskProcessor {
            override suspend fun execute(
                task: BackgroundTaskStore.Task,
                report: suspend (Int, String, String?) -> Unit
            ) {
                executed = true
            }
        })

        val task = app.taskStore.create("Paused worker", "Must remain paused", "Test-only local execution")
        app.taskStore.transition(task.id, BackgroundTaskStore.Status.PAUSED)
        val worker = TestListenableWorkerBuilder<BackgroundTaskWorker>(context)
            .setInputData(workDataOf(BackgroundTaskWorker.KEY_TASK_ID to task.id))
            .build()

        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success().javaClass, result.javaClass)
        assertFalse(executed)
        assertEquals(BackgroundTaskStore.Status.PAUSED, app.taskStore.get(task.id)?.status)
    }

    @Test
    fun retryableProcessorFailureRequeuesTaskForAnotherAttempt() = runBlocking {
        app.configureTaskProcessor(object : BackgroundTaskProcessor {
            override suspend fun execute(
                task: BackgroundTaskStore.Task,
                report: suspend (Int, String, String?) -> Unit
            ) {
                throw RetryableTaskException("Temporary test failure")
            }
        })

        val task = app.taskStore.create("Retry worker", "Retry after transient failure", "Test-only local execution")
        val worker = TestListenableWorkerBuilder<BackgroundTaskWorker>(context)
            .setInputData(workDataOf(BackgroundTaskWorker.KEY_TASK_ID to task.id))
            .build()

        val result = worker.doWork()
        val saved = app.taskStore.get(task.id)

        assertEquals(ListenableWorker.Result.retry().javaClass, result.javaClass)
        assertEquals(BackgroundTaskStore.Status.QUEUED, saved?.status)
        assertEquals(1, saved?.retryCount)
    }
}
