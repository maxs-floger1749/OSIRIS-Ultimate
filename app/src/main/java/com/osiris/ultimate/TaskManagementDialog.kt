package com.osiris.ultimate

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Native task-management surface. The store remains authoritative; every
 * action re-reads persisted state and refreshes the list after mutation.
 */
internal class TaskManagementDialog(private val context: Context) {
    private val app = context.applicationContext as OsirisApplication
    private val store = app.taskStore
    private val scheduler = BackgroundTaskScheduler(app)

    fun show() = showList()

    private fun showList() {
        val handler = Handler(Looper.getMainLooper())
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "osiris-task-list").apply { isDaemon = true }
        }
        val refreshInFlight = AtomicBoolean(false)
        val dismissed = AtomicBoolean(false)
        val visibleTasks = mutableListOf<BackgroundTaskStore.Task>()
        val adapter = ArrayAdapter(
            context,
            android.R.layout.simple_list_item_1,
            mutableListOf<String>()
        )
        val list = ListView(context).apply {
            this.adapter = adapter
            dividerHeight = 1
        }
        val dialog = AlertDialog.Builder(context)
            .setTitle("Фоновые задачи")
            .setView(list)
            .setNegativeButton("Закрыть", null)
            .setNeutralButton("Обновить", null)
            .create()

        // File I/O and JSON parsing stay off the UI thread. A single-flight
        // guard prevents a slow read from accumulating timer/manual refreshes.
        val refresh: () -> Unit = {
            if (!dismissed.get() && dialog.isShowing &&
                refreshInFlight.compareAndSet(false, true)
            ) {
                try {
                    ioExecutor.execute {
                        val result = runCatching { store.list() }
                        handler.post {
                            try {
                                if (!dismissed.get() && dialog.isShowing) {
                                    adapter.clear()
                                    visibleTasks.clear()
                                    result.onSuccess { tasks ->
                                        visibleTasks.addAll(tasks.take(50))
                                        if (visibleTasks.isEmpty()) {
                                            adapter.add("Список пуст. Запустите исследование командой «исследуй: тема».")
                                        } else {
                                            visibleTasks.forEach { task ->
                                                adapter.add(
                                                    "${statusLabel(task.status)} • ${task.progress}%\n" +
                                                        "${task.title}\nID: ${task.id.take(8)}"
                                                )
                                            }
                                        }
                                        dialog.setTitle(
                                            if (tasks.size > 50) "Фоновые задачи (${tasks.size}, последние 50)"
                                            else "Фоновые задачи (${tasks.size})"
                                        )
                                    }.onFailure { error ->
                                        adapter.add("Не удалось загрузить список: ${error.message ?: "неизвестная ошибка"}")
                                        dialog.setTitle("Фоновые задачи")
                                    }
                                    adapter.notifyDataSetChanged()
                                }
                            } finally {
                                refreshInFlight.set(false)
                            }
                        }
                    }
                } catch (_: RejectedExecutionException) {
                    refreshInFlight.set(false)
                }
            }
        }

        val poll = object : Runnable {
            override fun run() {
                if (!dialog.isShowing || dismissed.get()) return
                refresh()
                handler.postDelayed(this, REFRESH_INTERVAL_MS)
            }
        }

        list.setOnItemClickListener { _, _, index, _ ->
            visibleTasks.getOrNull(index)?.let(::showDetails)
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { refresh() }
            refresh()
            handler.postDelayed(poll, REFRESH_INTERVAL_MS)
        }
        dialog.setOnDismissListener {
            dismissed.set(true)
            handler.removeCallbacks(poll)
            ioExecutor.shutdownNow()
        }
        dialog.show()
    }

    private fun showDetails(task: BackgroundTaskStore.Task) {
        val current = runCatching { store.get(task.id) }.getOrNull() ?: run {
            showList()
            return
        }
        val updated = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(current.updatedAtMillis))
        val body = buildString {
            append("ID: ${current.id}\n")
            append("Статус: ${statusLabel(current.status)}\n")
            append("Прогресс: ${current.progress}%\n")
            append("Этап: ${current.currentStep.ifBlank { "ожидает выполнения" }}\n")
            append("Цель: ${current.goal}\n")
            append("Разрешения: ${current.permissionScope}\n")
            append("Повторные попытки: ${current.retryCount}\n")
            append("Обновлена: $updated\n\n")
            append("Результат:\n")
            append(current.output.ifBlank { "Результат пока не сохранён." })
        }
        val scroll = ScrollView(context)
        val text = TextView(context).apply {
            this.text = body
            textSize = 14f
            setTextColor(0xFFECECEC.toInt())
            setPadding(40, 24, 40, 24)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        scroll.addView(text)
        val status = current.status
        val canPause = status == BackgroundTaskStore.Status.QUEUED || status == BackgroundTaskStore.Status.RUNNING
        val canResume = status == BackgroundTaskStore.Status.PAUSED || status == BackgroundTaskStore.Status.FAILED
        val canCancel = canPause || canResume
        val canDelete = status == BackgroundTaskStore.Status.CANCELLED ||
            status == BackgroundTaskStore.Status.COMPLETED ||
            status == BackgroundTaskStore.Status.FAILED

        val builder = AlertDialog.Builder(context)
            .setTitle(current.title)
            .setView(scroll)
            .setNegativeButton("Назад", null)
        if (canPause || canResume) {
            builder.setPositiveButton(if (canPause) "Пауза" else "Продолжить") { _, _ ->
                runAction(current.id) {
                    if (canPause) scheduler.pause(current.id)
                    else scheduler.resume(current.id, requiresNetwork = true)
                }
            }
        }
        if (canCancel) {
            builder.setNeutralButton("Отменить") { _, _ ->
                runAction(current.id) { scheduler.cancel(current.id) }
            }
        } else if (canDelete) {
            builder.setNeutralButton("Удалить") { _, _ ->
                AlertDialog.Builder(context)
                    .setTitle("Удалить задачу?")
                    .setMessage("Будет удалена сохранённая карточка задачи и её результат.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Удалить") { _, _ ->
                        runAction(current.id) {
                            check(store.deleteTerminal(current.id)) { "Удалять можно только терминальные задачи." }
                        }
                    }
                    .show()
            }
        }
        builder.show()
    }

    private fun runAction(taskId: String, action: () -> Unit) {
        val result = runCatching(action)
        if (result.isFailure) {
            AlertDialog.Builder(context)
                .setTitle("Не удалось изменить задачу")
                .setMessage(result.exceptionOrNull()?.message ?: "Неизвестная ошибка")
                .setPositiveButton("ОК") { _, _ -> showDetailsIfPresent(taskId) }
                .show()
        } else {
            showList()
        }
    }

    private fun showDetailsIfPresent(taskId: String) {
        store.get(taskId)?.let(::showDetails) ?: showList()
    }

    private fun statusLabel(status: BackgroundTaskStore.Status): String = when (status) {
        BackgroundTaskStore.Status.QUEUED -> "В очереди"
        BackgroundTaskStore.Status.RUNNING -> "Выполняется"
        BackgroundTaskStore.Status.PAUSED -> "На паузе"
        BackgroundTaskStore.Status.CANCELLED -> "Отменена"
        BackgroundTaskStore.Status.COMPLETED -> "Завершена"
        BackgroundTaskStore.Status.FAILED -> "Ошибка"
    }

    private companion object {
        const val REFRESH_INTERVAL_MS = 2_500L
    }
}
