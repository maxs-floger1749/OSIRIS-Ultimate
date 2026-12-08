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
        val initial = try {
            store.get(taskId) ?: return Result.failure()
        } catch (_: IOException) {
            return Result.retry()
        }

        when (initial.status) {
            BackgroundTaskStore.Status.CANCELLED,
            BackgroundTaskStore.Status.PAUSED,
            BackgroundTaskStore.Status.COMPLETED -> return Result.success()
            BackgroundTaskStore.Status.FAILED -> return Result.failure()
            BackgroundTaskStore.Status.QUEUED -> {
                // A pause/cancel can race with a worker starting. Treat the state
                // store as authoritative rather than allowing a stale transition
                // to turn a user-paused task into a failed WorkRequest.
                try {
                    store.transition(taskId, BackgroundTaskStore.Status.RUNNING)
                } catch (_: IllegalArgumentException) {
                    return resultForCurrentState(taskId)
                }
            }
            BackgroundTaskStore.Status.RUNNING -> Unit // WorkManager retry in the same process.
        }

        val running = try {
            store.get(taskId) ?: return Result.failure()
        } catch (_: IOException) {
            return Result.retry()
        }
        if (running.status != BackgroundTaskStore.Status.RUNNING) {
            return resultForStatus(running.status)
        }

        val processor = (applicationContext as? OsirisApplication)?.taskProcessor
        if (processor == null) {
            // Do not overwrite a concurrent user pause/cancel with a failure.
            val latest = store.get(taskId) ?: return Result.failure()
            if (latest.status != BackgroundTaskStore.Status.RUNNING) return resultForStatus(latest.status)
            store.updateProgress(taskId, latest.progress, "Execution engine unavailable",
                "No BackgroundTaskProcessor is configured in this app build.")
            store.transition(taskId, BackgroundTaskStore.Status.FAILED)
            return Result.failure()
        }

        return try {
            processor.execute(running) { progress, step, output ->
                val latest = store.get(taskId) ?: throw IllegalStateException("Task no longer exists.")
                if (latest.status != BackgroundTaskStore.Status.RUNNING) {
                    throw CancellationException("Task is no longer running.")
                }
                store.updateProgress(taskId, progress, step, output)
                setProgress(Data.Builder().putInt(KEY_PROGRESS, progress).putString(KEY_STEP, step).build())
            }
            val latest = store.get(taskId)
            when (latest?.status) {
                BackgroundTaskStore.Status.CANCELLED,
                BackgroundTaskStore.Status.PAUSED -> Result.success()
                BackgroundTaskStore.Status.RUNNING -> {
                    store.transition(taskId, BackgroundTaskStore.Status.COMPLETED)
                    Result.success()
                }
                BackgroundTaskStore.Status.COMPLETED -> Result.success()
                BackgroundTaskStore.Status.QUEUED -> Result.retry()
                BackgroundTaskStore.Status.FAILED -> Result.failure()
                null -> Result.failure()
            }
        } catch (cancelled: CancellationException) {
            // If WorkManager stops execution without an explicit user state change,
            // leave the task resumable. Pause/cancel already changed the stored state.
            runCatching {
                if (store.get(taskId)?.status == BackgroundTaskStore.Status.RUNNING) {
                    store.transition(taskId, BackgroundTaskStore.Status.QUEUED)
                }
            }
            throw cancelled
        } catch (_: RetryableTaskException) {
            val latest = store.get(taskId)
            if (latest?.status == BackgroundTaskStore.Status.RUNNING) {
                store.transition(taskId, BackgroundTaskStore.Status.QUEUED)
                Result.retry()
            } else {
                resultForCurrentState(taskId)
            }
        } catch (failure: Exception) {
            val latest = store.get(taskId)
            if (latest?.status == BackgroundTaskStore.Status.RUNNING) {
                store.updateProgress(taskId, latest.progress, "Task failed",
                    failure.message?.take(20_000) ?: failure.javaClass.simpleName)
                store.transition(taskId, BackgroundTaskStore.Status.FAILED)
                Result.failure()
            } else {
                resultForCurrentState(taskId)
            }
        }
    }

    private fun resultForCurrentState(taskId: String): Result =
        runCatching { store.get(taskId)?.status }
            .fold(
                onSuccess = { status -> status?.let(::resultForStatus) ?: Result.failure() },
                onFailure = { Result.retry() }
            )

    private fun resultForStatus(status: BackgroundTaskStore.Status): Result = when (status) {
        BackgroundTaskStore.Status.QUEUED,
        BackgroundTaskStore.Status.RUNNING -> Result.retry()
        BackgroundTaskStore.Status.PAUSED,
        BackgroundTaskStore.Status.CANCELLED,
        BackgroundTaskStore.Status.COMPLETED -> Result.success()
        BackgroundTaskStore.Status.FAILED -> Result.failure()
    }

    companion object {
        const val KEY_TASK_ID = "osiris.background.task_id"
        const val KEY_PROGRESS = "osiris.background.progress"
        const val KEY_STEP = "osiris.background.step"
    }
}
