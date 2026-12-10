package com.osiris.ultimate

import android.Manifest
import android.app.NotificationManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackgroundTaskNotificationTest {
    @Test
    fun applicationCreatesBackgroundTaskNotificationChannel() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        assertNotNull(manager.getNotificationChannel(TaskNotificationPublisher.CHANNEL_ID))
    }

    @Test
    fun publisherPostsNotificationsForTerminalTasksOnly() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(
                context.packageName,
                Manifest.permission.POST_NOTIFICATIONS
            )
        }

        val manager = context.getSystemService(NotificationManager::class.java)
        val id = "notification-test-${System.nanoTime()}"
        val queuedNotificationId = "$id-queued".hashCode()
        val completedNotificationId = "$id-completed".hashCode()
        val failedNotificationId = "$id-failed".hashCode()
        val now = System.currentTimeMillis()
        fun task(status: BackgroundTaskStore.Status) = BackgroundTaskStore.Task(
            id = "$id-${status.name.lowercase()}",
            title = "Notification integration test",
            goal = "Verify task notification delivery",
            permissionScope = "Test only",
            status = status,
            progress = if (status == BackgroundTaskStore.Status.COMPLETED) 100 else 0,
            currentStep = "Integration test",
            output = "Test result",
            retryCount = 0,
            createdAtMillis = now,
            updatedAtMillis = now
        )

        try {
            TaskNotificationPublisher.publish(context, task(BackgroundTaskStore.Status.QUEUED))
            assertTrue(manager.activeNotifications.none { it.id == queuedNotificationId })

            TaskNotificationPublisher.publish(context, task(BackgroundTaskStore.Status.COMPLETED))
            assertTrue(manager.activeNotifications.any { it.id == completedNotificationId })

            TaskNotificationPublisher.publish(context, task(BackgroundTaskStore.Status.FAILED))
            assertTrue(manager.activeNotifications.any { it.id == failedNotificationId })
        } finally {
            manager.cancel(queuedNotificationId)
            manager.cancel(completedNotificationId)
            manager.cancel(failedNotificationId)
        }
    }
}
