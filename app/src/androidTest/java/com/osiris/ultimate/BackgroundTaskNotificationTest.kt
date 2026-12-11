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
    fun publisherDoesNotPostNotificationsForQueuedTasks() {
        val context = grantNotificationPermissionAndGetContext()
        val manager = context.getSystemService(NotificationManager::class.java)
        val task = task(BackgroundTaskStore.Status.QUEUED)
        val notificationId = task.id.hashCode()
        try {
            TaskNotificationPublisher.publish(context, task)
            assertTrue(manager.activeNotifications.none { it.id == notificationId })
        } finally {
            manager.cancel(notificationId)
        }
    }

    @Test
    fun publisherPostsCompletionNotification() {
        val context = grantNotificationPermissionAndGetContext()
        val manager = context.getSystemService(NotificationManager::class.java)
        val task = task(BackgroundTaskStore.Status.COMPLETED)
        val notificationId = task.id.hashCode()
        try {
            TaskNotificationPublisher.publish(context, task)
            assertTrue(manager.activeNotifications.any { it.id == notificationId })
        } finally {
            manager.cancel(notificationId)
        }
    }

    @Test
    fun publisherPostsFailureNotification() {
        val context = grantNotificationPermissionAndGetContext()
        val manager = context.getSystemService(NotificationManager::class.java)
        val task = task(BackgroundTaskStore.Status.FAILED)
        val notificationId = task.id.hashCode()
        try {
            TaskNotificationPublisher.publish(context, task)
            assertTrue(manager.activeNotifications.any { it.id == notificationId })
        } finally {
            manager.cancel(notificationId)
        }
    }

    private fun grantNotificationPermissionAndGetContext() =
        InstrumentationRegistry.getInstrumentation().run {
            val context = targetContext
            if (Build.VERSION.SDK_INT >= 33) {
                uiAutomation.grantRuntimePermission(
                    context.packageName,
                    Manifest.permission.POST_NOTIFICATIONS
                )
            }
            context
        }

    private fun task(status: BackgroundTaskStore.Status): BackgroundTaskStore.Task {
        val now = System.currentTimeMillis()
        return BackgroundTaskStore.Task(
            id = "notification-test-${status.name.lowercase()}-${System.nanoTime()}",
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
    }
}
