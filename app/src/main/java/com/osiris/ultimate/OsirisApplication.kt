package com.osiris.ultimate

import android.app.Application

class OsirisApplication : Application() {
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
