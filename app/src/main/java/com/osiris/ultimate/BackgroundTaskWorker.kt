package com.osiris.ultimate

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import java.io.IOException
import kotlinx.coroutines.CancellationException

internal interface BackgroundTaskProcessor {
    suspend fun execute(task: BackgroundTaskStore.Task, report: suspend (Int, String, String?) -> Unit)
}

internal class RetryableTaskException(message: String, cause: Throwable? = null) : Exception(message, cause)

class BackgroundTaskWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    private val store by lazy { (applicationContext as OsirisApplication).taskStore }

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.failure()
        val task = try {
            store.get(taskId) ?: return Result.failure()
        } catch (error: IOException) {
            return Result.retry()
        }

        when (task.status) {
            BackgroundTaskStore.Status.CANCELLED,
            BackgroundTaskStore.Status.PAUSED,
            BackgroundTaskStore.Status.COMPLETED -> return Result.success()
            BackgroundTaskStore.Status.FAILED -> return Result.failure()
            BackgroundTaskStore.Status.QUEUED -> store.transition(taskId, BackgroundTaskStore.Status.RUNNING)
            BackgroundTaskStore.Status.RUNNING -> Unit // WorkManager may be retrying after process death.
        }

        val processor = (applicationContext as? OsirisApplication)?.taskProcessor
        if (processor == null) {
            store.updateProgress(taskId, task.progress, "Execution engine unavailable",
                "No BackgroundTaskProcessor is configured in this app build.")
            store.transition(taskId, BackgroundTaskStore.Status.FAILED)
            return Result.failure()
        }

        return try {
            val current = store.get(taskId) ?: return Result.failure()
            processor.execute(current) { progress, step, output ->
                store.updateProgress(taskId, progress, step, output)
                setProgress(Data.Builder().putInt(KEY_PROGRESS, progress).putString(KEY_STEP, step).build())
            }
            val latest = store.get(taskId)
            if (latest?.status == BackgroundTaskStore.Status.CANCELLED ||
                latest?.status == BackgroundTaskStore.Status.PAUSED) {
                Result.success()
            } else {
                store.transition(taskId, BackgroundTaskStore.Status.COMPLETED)
                Result.success()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (retryable: RetryableTaskException) {
            store.transition(taskId, BackgroundTaskStore.Status.QUEUED)
            Result.retry()
        } catch (failure: Exception) {
            val latest = store.get(taskId)
            if (latest?.status == BackgroundTaskStore.Status.RUNNING) {
                store.updateProgress(taskId, latest.progress, "Task failed",
                    failure.message?.take(20_000) ?: failure.javaClass.simpleName)
                store.transition(taskId, BackgroundTaskStore.Status.FAILED)
            }
            Result.failure()
        }
    }

    override fun onStopped() {
        super.onStopped()
        runCatching {
            val taskId = inputData.getString(KEY_TASK_ID) ?: return@runCatching
            if (store.get(taskId)?.status == BackgroundTaskStore.Status.RUNNING) {
                store.transition(taskId, BackgroundTaskStore.Status.QUEUED)
            }
        }
    }

    companion object {
        const val KEY_TASK_ID = "osiris.background.task_id"
        const val KEY_PROGRESS = "osiris.background.progress"
        const val KEY_STEP = "osiris.background.step"
    }
}
