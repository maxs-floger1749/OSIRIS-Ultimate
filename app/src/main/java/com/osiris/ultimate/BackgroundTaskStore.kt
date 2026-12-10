package com.osiris.ultimate

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Durable task state; execution and scheduling are separate components. */
internal class BackgroundTaskStore(private val directory: File) {
    enum class Status { QUEUED, RUNNING, PAUSED, CANCELLED, COMPLETED, FAILED }

    data class Task(
        val id: String, val title: String, val goal: String, val permissionScope: String,
        val status: Status, val progress: Int, val currentStep: String, val output: String,
        val retryCount: Int, val createdAtMillis: Long, val updatedAtMillis: Long
    )

    private val file = File(directory, "background_tasks.json")
    private val temp = File(directory, "background_tasks.json.tmp")
    private val restoreTemp = File(directory, "background_tasks.json.restore")
    private val backup = File(directory, "background_tasks.json.bak")
    private val maxTasks = 100

    init {
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Unable to create task storage directory.")
    }

    @Synchronized
    fun create(title: String, goal: String, permissionScope: String): Task {
        val t = title.trim()
        val g = goal.trim()
        val scope = permissionScope.trim()
        require(t.isNotEmpty() && t.length <= 160) { "Task title must contain 1–160 characters." }
        require(g.isNotEmpty() && g.length <= 8_000) { "Task goal must contain 1–8000 characters." }
        require(scope.isNotEmpty() && scope.length <= 2_000) { "An explicit permission scope is required." }
        val existing = readAll()
        require(existing.size < maxTasks) { "Task limit reached. Delete old tasks before creating another." }
        val now = System.currentTimeMillis()
        val task = Task(java.util.UUID.randomUUID().toString(), t, g, scope, Status.QUEUED, 0, "", "", 0, now, now)
        write(existing + task)
        return task
    }

    @Synchronized fun get(id: String): Task? = readAll().firstOrNull { it.id == id }
    @Synchronized fun list(): List<Task> = readAll().sortedByDescending { it.createdAtMillis }


    /** Delete only terminal tasks so running work cannot lose its durable state. */
    @Synchronized
    fun deleteTerminal(id: String): Boolean {
        val tasks = readAll().toMutableList()
        val index = tasks.indexOfFirst { it.id == id }
        if (index < 0) return false
        if (tasks[index].status !in setOf(Status.CANCELLED, Status.COMPLETED, Status.FAILED)) return false
        tasks.removeAt(index)
        write(tasks)
        return true
    }

    @Synchronized
    fun transition(id: String, status: Status): Task {
        val tasks = readAll().toMutableList()
        val index = tasks.indexOfFirst { it.id == id }
        require(index >= 0) { "Task not found." }
        val old = tasks[index]
        require(allowed(old.status, status)) { "Invalid task transition: " + old.status + " -> " + status }
        val updated = old.copy(
            status = status,
            progress = if (status == Status.COMPLETED) 100 else old.progress,
            retryCount = if (old.status == Status.FAILED && status == Status.QUEUED) old.retryCount + 1 else old.retryCount,
            updatedAtMillis = System.currentTimeMillis()
        )
        tasks[index] = updated
        write(tasks)
        return updated
    }

    /**
     * Apply a lifecycle transition only while the current state is one of the
     * expected states. This makes command handling race-safe against worker
     * completion, cancellation, and recovery.
     */
    @Synchronized
    fun transitionIfStatus(id: String, expected: Set<Status>, status: Status): Task? {
        val tasks = readAll().toMutableList()
        val index = tasks.indexOfFirst { it.id == id }
        if (index < 0) return null
        val old = tasks[index]
        if (old.status !in expected) return null
        require(allowed(old.status, status)) { "Invalid task transition: " + old.status + " -> " + status }
        val updated = old.copy(
            status = status,
            progress = if (status == Status.COMPLETED) 100 else old.progress,
            retryCount = if (old.status == Status.FAILED && status == Status.QUEUED) old.retryCount + 1 else old.retryCount,
            updatedAtMillis = System.currentTimeMillis()
        )
        tasks[index] = updated
        write(tasks)
        return updated
    }

    @Synchronized
    fun updateProgress(id: String, progress: Int, step: String, output: String? = null): Task {
        require(progress in 0..100 && step.length <= 500 && (output == null || output.length <= 20_000))
        val tasks = readAll().toMutableList()
        val index = tasks.indexOfFirst { it.id == id }
        require(index >= 0) { "Task not found." }
        val old = tasks[index]
        require(old.status == Status.RUNNING) { "Only running tasks can report progress." }
        val updated = old.copy(progress = progress, currentStep = step, output = output ?: old.output, updatedAtMillis = System.currentTimeMillis())
        tasks[index] = updated
        write(tasks)
        return updated
    }

    /** Atomically completes a task only if it is still RUNNING. */
    @Synchronized
    fun completeIfRunning(id: String): Task? = mutateRunning(id) { old ->
        old.copy(status = Status.COMPLETED, progress = 100, updatedAtMillis = System.currentTimeMillis())
    }

    /** Atomically records a terminal failure only if it is still RUNNING. */
    @Synchronized
    fun failIfRunning(id: String, step: String, output: String): Task? {
        require(step.length <= 500 && output.length <= 20_000)
        return mutateRunning(id) { old ->
            old.copy(status = Status.FAILED, currentStep = step, output = output, updatedAtMillis = System.currentTimeMillis())
        }
    }

    /** Atomically makes an interrupted/retryable task eligible for another worker attempt. */
    @Synchronized
    fun requeueIfRunning(id: String): Task? = mutateRunning(id) { old ->
        old.copy(status = Status.QUEUED, retryCount = old.retryCount + 1, updatedAtMillis = System.currentTimeMillis())
    }

    /** Requeue RUNNING records after process death; workers must be idempotent. */
    @Synchronized
    fun recoverInterruptedTasks(): List<Task> {
        val tasks = readAll().map {
            if (it.status == Status.RUNNING) it.copy(status = Status.QUEUED, updatedAtMillis = System.currentTimeMillis()) else it
        }
        write(tasks)
        return tasks.filter { it.status == Status.QUEUED }.sortedByDescending { it.createdAtMillis }
    }

    private fun mutateRunning(id: String, transform: (Task) -> Task): Task? {
        val tasks = readAll().toMutableList()
        val index = tasks.indexOfFirst { it.id == id }
        require(index >= 0) { "Task not found." }
        val old = tasks[index]
        if (old.status != Status.RUNNING) return null
        val updated = transform(old)
        tasks[index] = updated
        write(tasks)
        return updated
    }

    private fun allowed(from: Status, to: Status): Boolean = when (from) {
        Status.QUEUED -> to == Status.RUNNING || to == Status.PAUSED || to == Status.CANCELLED
        Status.RUNNING -> to == Status.QUEUED || to == Status.PAUSED || to == Status.CANCELLED || to == Status.COMPLETED || to == Status.FAILED
        Status.PAUSED -> to == Status.QUEUED || to == Status.CANCELLED
        Status.FAILED -> to == Status.QUEUED || to == Status.CANCELLED
        Status.CANCELLED, Status.COMPLETED -> false
    }

    private fun readAll(): List<Task> {
        if (!file.exists()) {
            if (!backup.exists()) return emptyList()
            return readTasks(backup).also { restoreBackupAsPrimary() }
        }

        return try {
            readTasks(file)
        } catch (primaryFailure: IOException) {
            if (!backup.exists()) throw primaryFailure
            val recovered = readTasks(backup)
            restoreBackupAsPrimary()
            recovered
        }
    }

    private fun readTasks(source: File): List<Task> {
        try {
            val array = JSONArray(source.readText(Charsets.UTF_8))
            val tasks = (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                Task(o.getString("id"), o.getString("title"), o.getString("goal"), o.getString("permissionScope"),
                    Status.valueOf(o.getString("status")), o.getInt("progress"), o.optString("currentStep", ""),
                    o.optString("output", ""), o.optInt("retryCount", 0), o.getLong("createdAtMillis"), o.getLong("updatedAtMillis"))
            }
            require(tasks.size <= maxTasks) { "Task store exceeds its maximum record count." }
            require(tasks.map { it.id }.distinct().size == tasks.size) { "Duplicate task identifiers." }
            tasks.forEach { task ->
                require(task.id.isNotBlank() && task.id.length <= 128) { "Invalid task identifier." }
                require(task.title.isNotBlank() && task.title.length <= 160) { "Invalid task title." }
                require(task.goal.isNotBlank() && task.goal.length <= 8_000) { "Invalid task goal." }
                require(task.permissionScope.isNotBlank() && task.permissionScope.length <= 2_000) { "Invalid task permission scope." }
                require(task.progress in 0..100 && task.retryCount >= 0) { "Invalid task progress or retry count." }
                require(task.currentStep.length <= 500 && task.output.length <= 20_000) { "Task metadata exceeds its size limit." }
                require(task.createdAtMillis >= 0L && task.updatedAtMillis >= 0L) { "Invalid task timestamps." }
            }
            return tasks
        } catch (e: JSONException) {
            throw IOException("Task store contains invalid data in " + source.name + ".", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("Task store contains an unknown status in " + source.name + ".", e)
        }
    }

    /**
     * Restore through a staging file. Keep the backup until the primary file has
     * been replaced successfully, so another interruption remains recoverable.
     */
    private fun restoreBackupAsPrimary() {
        if (restoreTemp.exists() && !restoreTemp.delete()) {
            throw IOException("Unable to clear task restore staging file.")
        }
        backup.copyTo(restoreTemp, overwrite = true)
        FileOutputStream(restoreTemp, true).use { it.fd.sync() }
        if (file.exists() && !file.delete()) throw IOException("Unable to replace damaged task data.")
        if (!restoreTemp.renameTo(file)) throw IOException("Unable to restore task data from backup.")
    }

    private fun write(tasks: List<Task>) {
        val array = JSONArray()
        tasks.forEach { t -> array.put(JSONObject().apply {
            put("id", t.id); put("title", t.title); put("goal", t.goal); put("permissionScope", t.permissionScope)
            put("status", t.status.name); put("progress", t.progress); put("currentStep", t.currentStep)
            put("output", t.output); put("retryCount", t.retryCount); put("createdAtMillis", t.createdAtMillis)
            put("updatedAtMillis", t.updatedAtMillis)
        }) }
        if (temp.exists() && !temp.delete()) throw IOException("Unable to clear task staging file.")
        FileOutputStream(temp).use { it.write(array.toString().toByteArray(Charsets.UTF_8)); it.fd.sync() }
        if (backup.exists() && !backup.delete()) throw IOException("Unable to clear task backup.")
        val hadFile = file.exists()
        if (hadFile && !file.renameTo(backup)) throw IOException("Unable to preserve task data.")
        if (!temp.renameTo(file)) {
            if (hadFile) backup.renameTo(file)
            throw IOException("Unable to commit task data.")
        }
        if (backup.exists()) backup.delete()
    }
}
