package com.omnicontrol.mcp

import android.content.Context
import com.omnicontrol.capture.ScreenCaptureState
import com.omnicontrol.engine.TaskDefinition
import com.omnicontrol.engine.TaskEngine
import com.omnicontrol.engine.TaskRun
import com.omnicontrol.engine.TaskStateStore
import com.omnicontrol.engine.TaskStatus
import com.omnicontrol.overlay.OverlayCommandBus
import com.omnicontrol.security.ControlSafetyState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Durable task storage in app-private files (survives reconnects and restarts). */
class FileTaskStateStore(private val file: File) : TaskStateStore {
    private val lock = Any()

    override fun save(run: TaskRun) = synchronized(lock) {
        val all = readAll()
        all.put(run.definition.taskId, run.toJson())
        file.parentFile?.mkdirs()
        file.writeText(all.toString())
    }

    override fun load(taskId: String): TaskRun? = synchronized(lock) {
        readAll().optJSONObject(taskId)?.let { TaskRun.fromJson(it) }
    }

    override fun remove(taskId: String) = synchronized(lock) {
        val all = readAll()
        all.remove(taskId)
        file.parentFile?.mkdirs()
        file.writeText(all.toString())
    }

    override fun list(): List<TaskRun> = synchronized(lock) {
        val all = readAll()
        all.keys().asSequence().mapNotNull { key ->
            all.optJSONObject(key)?.let { TaskRun.fromJson(it) }
        }.sortedByDescending { it.updatedAt }.toList()
    }

    private fun readAll(): JSONObject =
        runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
}

/**
 * Owns running tasks on the phone.
 *
 * `start` returns at once with a task id; the task runs on a single background
 * thread so two AI tasks cannot fight over the screen. Cancellation is a flag
 * checked before every step and retry, and `emergencyStop` cancels everything
 * and switches remote control off.
 */
class TaskManager(private val context: Context) {
    private val store = FileTaskStateStore(File(context.filesDir, "tasks/state.json"))
    private val engine = TaskEngine(store)
    private val executorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "omnicontrol-task").apply { isDaemon = true }
    }
    private val cancels = ConcurrentHashMap<String, AtomicBoolean>()
    private val active = ConcurrentHashMap<String, TaskRun>()

    fun start(definition: TaskDefinition): TaskRun {
        val cancelFlag = AtomicBoolean(false)
        cancels[definition.taskId] = cancelFlag
        val initial = TaskRun(definition, TaskStatus.RUNNING, startedAt = System.currentTimeMillis())
        active[definition.taskId] = initial
        executorService.execute { runTask(definition, cancelFlag, startAt = 0) }
        return initial
    }

    fun resume(taskId: String): JSONObject {
        val saved = store.load(taskId)
            ?: return JSONObject().put("ok", false).put("error", "Unknown task id")
        if (saved.status == TaskStatus.COMPLETED) {
            return JSONObject().put("ok", false).put("error", "Task already completed")
        }
        if (cancels[taskId]?.get() == false) {
            return JSONObject().put("ok", false).put("error", "Task is already running")
        }
        val cancelFlag = AtomicBoolean(false)
        cancels[taskId] = cancelFlag
        val startAt = saved.completedSteps.coerceIn(0, saved.definition.steps.size)
        executorService.execute { runTask(saved.definition, cancelFlag, startAt) }
        return JSONObject()
            .put("ok", true)
            .put("taskId", taskId)
            .put("resumedFromStep", startAt)
            .put("progressPercent", saved.progressPercent)
    }

    private fun runTask(definition: TaskDefinition, cancelFlag: AtomicBoolean, startAt: Int) {
        val stepExecutor = AndroidStepExecutor(context)
        val run = engine.run(
            definition = definition,
            executor = object : com.omnicontrol.engine.StepExecutor {
                override fun execute(step: com.omnicontrol.engine.TaskStep): com.omnicontrol.engine.StepOutcome {
                    ScreenCaptureState.taskId = definition.taskId
                    ScreenCaptureState.stepId = step.id
                    return stepExecutor.execute(step)
                }
            },
            cancelled = { cancelFlag.get() },
            onUpdate = { updated ->
                active[definition.taskId] = updated
                OverlayCommandBus.publishStatus(
                    context,
                    if (updated.status == TaskStatus.RUNNING) "WORKING" else updated.status.name,
                    "${updated.progressPercent}% · ${updated.currentStep?.description ?: updated.definition.title}"
                )
            },
            startAt = startAt
        )
        active[definition.taskId] = run
        ScreenCaptureState.taskId = ""
        ScreenCaptureState.stepId = ""
        cancels.remove(definition.taskId)
        OverlayCommandBus.publishStatus(
            context,
            if (run.status == TaskStatus.COMPLETED) "DONE" else "ERROR",
            "${run.progressPercent}% · ${run.lastMessage}"
        )
    }

    fun status(taskId: String?): JSONObject {
        if (!taskId.isNullOrBlank()) {
            val run = active[taskId] ?: store.load(taskId)
                ?: return JSONObject().put("ok", false).put("error", "Unknown task id")
            return JSONObject()
                .put("ok", true)
                .put("task", run.summaryJson())
                .put("definition", run.definition.toJson())
        }
        val list = JSONArray()
        val seen = HashSet<String>()
        active.values.sortedByDescending { it.updatedAt }.forEach { run ->
            seen.add(run.definition.taskId)
            list.put(run.summaryJson())
        }
        store.list().forEach { run ->
            if (seen.add(run.definition.taskId)) list.put(run.summaryJson())
        }
        return JSONObject().put("ok", true).put("tasks", list)
    }

    fun cancel(taskId: String): Boolean {
        val flag = cancels[taskId]
        if (flag != null) {
            flag.set(true)
            return true
        }
        val saved = store.load(taskId) ?: return false
        if (saved.status == TaskStatus.RUNNING || saved.status == TaskStatus.PENDING) {
            saved.status = TaskStatus.CANCELLED
            saved.lastMessage = "cancelled by client"
            saved.updatedAt = System.currentTimeMillis()
            store.save(saved)
            return true
        }
        return false
    }

    fun cancelAll(): Int {
        var count = 0
        cancels.keys.toList().forEach { id ->
            cancels[id]?.set(true)
            count++
        }
        return count
    }

    fun emergencyStop() {
        cancelAll()
        ControlSafetyState.setEnabled(context, false)
    }

    fun list(): List<TaskRun> = store.list()

    fun definition(taskId: String): TaskDefinition? = store.load(taskId)?.definition
}
