package com.osiris.ultimate

import android.app.Application
import android.util.Log

class OsirisApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        runCatching { configureTaskProcessor(WikipediaResearchProcessor()) }
            .onFailure { Log.e("OSIRIS", "Background research recovery failed.", it) }
    }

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
            scheduler.enqueue(task.id, requiresNetwork = true)
        }
    }
}
