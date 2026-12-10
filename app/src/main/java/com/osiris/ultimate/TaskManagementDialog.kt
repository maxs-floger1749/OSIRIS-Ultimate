package com.osiris.ultimate

import android.content.Context
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog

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
        val tasks = runCatching { store.list() }.getOrElse {
            AlertDialog.Builder(context)
                .setTitle("Фоновые задачи")
                .setMessage("Не удалось загрузить список: ${it.message}")
                .setPositiveButton("Закрыть", null)
                .show()
            return
        }
        val labels = tasks.take(50).map { task ->
            "${statusLabel(task.status)} • ${task.progress}%\n${task.title}\nID: ${task.id.take(8)}"
        }.toTypedArray()
        val builder = AlertDialog.Builder(context)
            .setTitle("Фоновые задачи (${tasks.size})")
        if (tasks.isEmpty()) {
            builder.setMessage("Список пуст. Запустите исследование командой «исследуй: тема».")
        } else {
            builder.setItems(labels) { _, index -> tasks.getOrNull(index)?.let(::showDetails) }
        }
        builder.setNegativeButton("Закрыть", null)
            .setNeutralButton("Обновить", null)
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                dialog.dismiss()
                showList()
            }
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
}
