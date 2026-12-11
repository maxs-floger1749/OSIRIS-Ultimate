package com.osiris.ultimate

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import java.text.DateFormat
import java.util.Date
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

    /**
     * Render the cached list item immediately, then refresh its detail snapshot
     * from disk on a dialog-scoped executor. All view changes stay on main.
     */
    private fun showDetails(task: BackgroundTaskStore.Task) {
        val handler = Handler(Looper.getMainLooper())
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "osiris-task-details").apply { isDaemon = true }
        }
        val dismissed = AtomicBoolean(false)
        val scroll = ScrollView(context)
        val text = TextView(context).apply {
            text = "Загрузка подробностей задачи…"
            textSize = 14f
            setTextColor(0xFFECECEC.toInt())
            setPadding(40, 24, 40, 24)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        scroll.addView(text)

        val builder = AlertDialog.Builder(context)
            .setTitle(task.title)
            .setView(scroll)
            .setNegativeButton("Назад", null)
            .setPositiveButton(" ", null)
            .setNeutralButton(" ", null)

        val dialog = builder.create()
        dialog.setOnDismissListener {
            dismissed.set(true)
            // Do not interrupt a file read while the dialog is being dismissed.
            ioExecutor.shutdown()
        }
        dialog.setOnShowListener {
            val positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            positive.visibility = View.GONE
            neutral.visibility = View.GONE
            try {
                ioExecutor.execute {
                    val result = runCatching { store.get(task.id) }
                    handler.post {
                        if (dismissed.get() || !dialog.isShowing) return@post
                        result.onSuccess { current ->
                            if (current == null) {
                                text.text = "Задача больше не найдена. Вернитесь к списку и обновите его."
                            } else {
                                dialog.setTitle(current.title)
                                text.text = formatDetails(current)
                                val canPause = current.status == BackgroundTaskStore.Status.QUEUED ||
                                    current.status == BackgroundTaskStore.Status.RUNNING
                                val canResume = current.status == BackgroundTaskStore.Status.PAUSED ||
                                    current.status == BackgroundTaskStore.Status.FAILED
                                val canCancel = canPause || canResume
                                val canDelete = current.status == BackgroundTaskStore.Status.CANCELLED ||
                                    current.status == BackgroundTaskStore.Status.COMPLETED ||
                                    current.status == BackgroundTaskStore.Status.FAILED

                                if (canPause || canResume) {
                                    positive.text = if (canPause) "Пауза" else "Продолжить"
                                    positive.visibility = View.VISIBLE
                                    positive.setOnClickListener {
                                        positive.isEnabled = false
                                        neutral.isEnabled = false
                                        dialog.dismiss()
                                        runActionAsync(task.id) {
                                            if (canPause) scheduler.pause(task.id)
                                            else scheduler.resume(task.id, requiresNetwork = true)
                                        }
                                    }
                                }
                                if (canCancel) {
                                    neutral.text = "Отменить"
                                    neutral.visibility = View.VISIBLE
                                    neutral.setOnClickListener {
                                        positive.isEnabled = false
                                        neutral.isEnabled = false
                                        dialog.dismiss()
                                        runActionAsync(task.id) { scheduler.cancel(task.id) }
                                    }
                                } else if (canDelete) {
                                    neutral.text = "Удалить"
                                    neutral.visibility = View.VISIBLE
                                    neutral.setOnClickListener {
                                        AlertDialog.Builder(context)
                                            .setTitle("Удалить задачу?")
                                            .setMessage("Будет удалена сохранённая карточка задачи и её результат.")
                                            .setNegativeButton("Отмена", null)
                                            .setPositiveButton("Удалить") { _, _ ->
                                                dialog.dismiss()
                                                runActionAsync(task.id) {
                                                    check(store.deleteTerminal(task.id)) {
                                                        "Удалять можно только терминальные задачи."
                                                    }
                                                }
                                            }
                                            .show()
                                    }
                                }
                            }
                        }.onFailure { error ->
                            text.text = "Не удалось загрузить подробности: ${error.message ?: "неизвестная ошибка"}"
                        }
                    }
                }
            } catch (_: RejectedExecutionException) {
                text.text = "Не удалось запустить загрузку подробностей."
            }
        }
        dialog.show()
    }

    /**
     * Scheduler transitions and task-store writes are synchronous APIs, so
     * never invoke them from a dialog button's main-thread callback.
     */
    private fun runActionAsync(taskId: String, action: () -> Unit) {
        val handler = Handler(Looper.getMainLooper())
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "osiris-task-action").apply { isDaemon = true }
        }
        try {
            executor.execute {
                val result = runCatching(action)
                executor.shutdown()
                handler.post {
                    if (result.isSuccess) {
                        showList()
                    } else {
                        AlertDialog.Builder(context)
                            .setTitle("Не удалось изменить задачу")
                            .setMessage(result.exceptionOrNull()?.message ?: "Неизвестная ошибка")
                            .setPositiveButton("ОК") { _, _ -> showList() }
                            .show()
                    }
                }
            }
        } catch (error: RejectedExecutionException) {
            executor.shutdownNow()
            AlertDialog.Builder(context)
                .setTitle("Не удалось изменить задачу")
                .setMessage(error.message ?: "Не удалось запустить фоновую операцию.")
                .setPositiveButton("ОК", null)
                .show()
        }
    }

    private fun formatDetails(current: BackgroundTaskStore.Task): String {
        val updated = DateFormat.getDateTimeInstance().format(Date(current.updatedAtMillis))
        return buildString {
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
