package com.osiris.ultimate

import android.app.Application

class OsirisApplication : Application() {\n    internal val taskStore: BackgroundTaskStore by lazy { BackgroundTaskStore(filesDir) }
    internal var taskProcessor: BackgroundTaskProcessor? = null
        private set

    /** Register the model/research executor before scheduling queued work. */
    internal fun configureTaskProcessor(processor: BackgroundTaskProcessor) {
        taskProcessor = processor
        val scheduler = BackgroundTaskScheduler(this)
        BackgroundTaskStore(filesDir).recoverInterruptedTasks().forEach { task ->
            scheduler.enqueue(task.id)
        }
    }
}
