package com.osiris.ultimate

import android.app.Application

class OsirisApplication : Application() {
    internal val taskStore: BackgroundTaskStore by lazy {
        BackgroundTaskStore(filesDir)
    }

    @Volatile
    internal var taskProcessor: BackgroundTaskProcessor? = null
        private set

    /** Register the model/research executor before scheduling queued work. */
    @Synchronized
    internal fun configureTaskProcessor(processor: BackgroundTaskProcessor) {
        taskProcessor = processor
        val scheduler = BackgroundTaskScheduler(this)
        taskStore.recoverInterruptedTasks().forEach { task ->
            scheduler.enqueue(task.id)
        }
    }
}
