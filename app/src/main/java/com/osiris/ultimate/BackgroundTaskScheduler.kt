package com.osiris.ultimate

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/** Unique WorkManager scheduling backed by BackgroundTaskStore state transitions. */
internal class BackgroundTaskScheduler(context: Context) {
    private val appContext = context.applicationContext
    private val workManager = WorkManager.getInstance(appContext)
    private val store = (appContext as OsirisApplication).taskStore

    fun enqueue(taskId: String, requiresNetwork: Boolean = false, replaceExisting: Boolean = false) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (requiresNetwork) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED)
            .build()
        val request = OneTimeWorkRequestBuilder<BackgroundTaskWorker>()
            .setInputData(workDataOf(BackgroundTaskWorker.KEY_TASK_ID to taskId))
            .setConstraints(constraints)
            .setBackoffCriteria( androidx.work.BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val policy = if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        workManager.enqueueUniqueWork(uniqueName(taskId), policy, request)
    }

    fun pause(taskId: String) {
        val status = store.get(taskId)?.status ?: return
        if (status == BackgroundTaskStore.Status.QUEUED || status == BackgroundTaskStore.Status.RUNNING) {
            store.transition(taskId, BackgroundTaskStore.Status.PAUSED)
            workManager.cancelUniqueWork(uniqueName(taskId))
        }
    }

    fun resume(taskId: String, requiresNetwork: Boolean = false) {
        val task = store.get(taskId) ?: return
        if (task.status == BackgroundTaskStore.Status.PAUSED ||
            task.status == BackgroundTaskStore.Status.FAILED) {
            store.transition(taskId, BackgroundTaskStore.Status.QUEUED)
            // Resume must replace an old WorkRequest that may still be cancelling.
            // KEEP could ignore this request and strand the durable task in QUEUED.
            enqueue(taskId, requiresNetwork, replaceExisting = true)
        }
    }

    fun cancel(taskId: String) {
        val status = store.get(taskId)?.status ?: return
        if (status == BackgroundTaskStore.Status.QUEUED ||
            status == BackgroundTaskStore.Status.RUNNING ||
            status == BackgroundTaskStore.Status.PAUSED ||
            status == BackgroundTaskStore.Status.FAILED) {
            store.transition(taskId, BackgroundTaskStore.Status.CANCELLED)
            workManager.cancelUniqueWork(uniqueName(taskId))
        }
    }

    companion object {
        private fun uniqueName(taskId: String) = "osiris-background-task-$taskId"
    }
}
