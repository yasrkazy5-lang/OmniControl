package com.omnicontrol.mcp

import android.content.Context
import com.omnicontrol.capture.ScreenCaptureState
import com.omnicontrol.diagnostics.ActivityOutcome
import com.omnicontrol.diagnostics.Diagnostics
import com.omnicontrol.engine.ActionPreviewBuilder
import com.omnicontrol.engine.AutoRecoveryPolicy
import com.omnicontrol.engine.TaskDefinition
import com.omnicontrol.engine.TaskEngine
import com.omnicontrol.engine.TaskLifecycle
import com.omnicontrol.engine.TaskRun
import com.omnicontrol.engine.TaskStateStore
import com.omnicontrol.engine.TaskStatus
import com.omnicontrol.overlay.OverlayCommandBus
import com.omnicontrol.security.ActionRisk
import com.omnicontrol.security.ControlSafetyState
import com.omnicontrol.security.ExecutionApprovalPolicy
import com.omnicontrol.security.PreviewApprovalRegistry
import com.omnicontrol.security.SafetySettings
import com.omnicontrol.security.TrustedExecutionMode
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
 * Thrown when a plan needs on-phone approval and no valid plan-bound approval
 * exists. Every execution path (MCP, routine screen, automatic recovery) goes
 * through this gate, so none can start an unapproved sensitive plan.
 */
class TaskApprovalRequiredException(message: String) : IllegalStateException(message)

/**
 * Owns running tasks on the phone.
 *
 * `start` returns at once with a task id; the task runs on a single background
 * thread so two AI tasks cannot fight over the screen. Cancellation is a flag
 * checked before every step and retry, and `emergencyStop` cancels everything
 * and switches remote control off.
 *
 * Resume is single-flight: a second resume while one is running is rejected,
 * and a resumed run continues after its last completed step without repeating
 * finished work.
 */
class TaskManager(private val context: Context) {
    private val store = FileTaskStateStore(File(context.filesDir, "tasks/state.json"))
    private val engine = TaskEngine(store)
    private val executorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "omnicontrol-task").apply { isDaemon = true }
    }
    private val cancels = ConcurrentHashMap<String, AtomicBoolean>()
    private val active = ConcurrentHashMap<String, TaskRun>()
    /** Signals a waiting MCP call the moment this task reaches a final state. */
    private val completion = ConcurrentHashMap<String, java.util.concurrent.CountDownLatch>()
    /** commandId -> taskId, so a retried command never runs twice. */
    private var commands = CommandLedger()
    private val commandFile = File(context.filesDir, "tasks/commands.json")

    /** Serialises start/resume/cancel decisions so two calls cannot race. */
    private val lifecycleLock = Any()

    /** Guards automatic recovery so two service starts cannot resume the same task. */
    private val recovering = java.util.concurrent.atomic.AtomicBoolean(false)

    init {
        runCatching { commands = CommandLedger.parse(commandFile.readText()) }
        // A run saved as running after a process restart has no thread. Mark it
        // interrupted so status is honest and resume can pick it up.
        runCatching {
            val now = System.currentTimeMillis()
            store.list().forEach { saved ->
                if (TaskLifecycle.markInterrupted(saved, now)) store.save(saved)
            }
        }
        runCatching {
            if (SafetySettings(context).autoRecovery) recoverInterrupted()
        }
    }

    fun start(
        definition: TaskDefinition,
        approvedPlanHash: String? = null,
        commandId: String = ""
    ): TaskRun {
        requirePlanApproval(definition, approvedPlanHash)
        val cancelFlag = AtomicBoolean(false)
        val initial = TaskRun(
            definition,
            TaskStatus.RUNNING,
            startedAt = System.currentTimeMillis(),
            approvedPlanHash = approvedPlanHash.orEmpty()
        )
        synchronized(lifecycleLock) {
            val existing = commands.taskIdFor(commandId)
            if (commandId.isNotBlank() && existing != null) {
                return store.load(existing) ?: initial
            }
            if (commandId.isNotBlank()) rememberCommand(commandId, definition.taskId)
            cancels[definition.taskId] = cancelFlag
            active[definition.taskId] = initial
            completion[definition.taskId] = java.util.concurrent.CountDownLatch(1)
            store.save(initial)
            executorService.execute {
                runTask(definition, cancelFlag, startAt = 0, resumeFrom = null, approvedPlanHash = approvedPlanHash.orEmpty())
            }
        }
        return initial
    }

    /** Task id already accepted for this command id, or null. */
    fun taskIdForCommand(commandId: String): String? =
        commands.taskIdFor(commandId)?.takeIf { it.isNotBlank() }

    private fun rememberCommand(commandId: String, taskId: String) {
        commands.remember(commandId, taskId)
        runCatching {
            commandFile.parentFile?.mkdirs()
            commandFile.writeText(commands.toJson().toString())
        }
    }

    /**
     * Blocks until the task finishes or [timeoutMs] expires. One MCP call can
     * then return the final result instead of many polling round trips.
     */
    fun waitFor(taskId: String, timeoutMs: Long): JSONObject {
        val startedAt = System.currentTimeMillis()
        val first = active[taskId] ?: store.load(taskId)
            ?: return JSONObject().put("ok", false).put("error", "Unknown task id")
        if (!TaskLifecycle.isActive(first.status)) {
            return JSONObject()
                .put("ok", true)
                .put("timedOut", false)
                .put("waitedMs", 0L)
                .put("task", first.summaryJson())
        }
        val latch = completion.computeIfAbsent(taskId) { java.util.concurrent.CountDownLatch(1) }
        // The task may have finished between the status read and the latch.
        val current = active[taskId] ?: store.load(taskId)
        if (current == null || !TaskLifecycle.isActive(current.status)) {
            return JSONObject()
                .put("ok", true)
                .put("timedOut", false)
                .put("waitedMs", 0L)
                .put("task", current?.summaryJson() ?: JSONObject())
        }
        val finished = runCatching {
            latch.await(timeoutMs.coerceIn(500L, 20000L), java.util.concurrent.TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
        val run = active[taskId] ?: store.load(taskId)
        return JSONObject()
            .put("ok", true)
            .put("timedOut", !finished)
            .put("waitedMs", System.currentTimeMillis() - startedAt)
            .put("task", run?.summaryJson() ?: JSONObject())
    }

    /**
     * True when this plan needs an explicit on-phone approval before it starts.
     * A plan with one sensitive step always needs it. Routine steps under the
     * "approve every action" or custom modes are approved per step instead, so
     * the owner is not asked twice for the same action.
     */
    fun requiresPlanApproval(definition: TaskDefinition): Boolean =
        ExecutionApprovalPolicy.riskForDefinition(definition) == ActionRisk.SENSITIVE

    private fun requirePlanApproval(definition: TaskDefinition, approvedPlanHash: String?) {
        if (!requiresPlanApproval(definition)) return
        val expected = ActionPreviewBuilder.build(definition).fingerprint()
        val hash = approvedPlanHash.orEmpty()
        if (hash != expected || !PreviewApprovalRegistry.isValid(hash)) {
            throw TaskApprovalRequiredException(
                "This plan needs a fresh on-phone approval. Show the preview and approve it before starting."
            )
        }
    }

    fun resume(taskId: String): JSONObject {
        val saved = store.load(taskId)
            ?: return JSONObject().put("ok", false).put("error", "Unknown task id")
        if (saved.status == TaskStatus.COMPLETED) {
            return JSONObject().put("ok", false).put("error", "Task already completed")
        }
        if (saved.definition.steps.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "Task has no steps")
        }
        if (requiresPlanApproval(saved.definition)) {
            val expected = ActionPreviewBuilder.build(saved.definition).fingerprint()
            if (saved.approvedPlanHash != expected || !PreviewApprovalRegistry.isValid(saved.approvedPlanHash)) {
                return JSONObject()
                    .put("ok", false)
                    .put("error", "This plan needs a fresh on-phone approval. Ask the phone owner to review and start it again.")
                    .put("approvalRequired", true)
            }
        }
        val startAt = saved.completedSteps.coerceIn(0, saved.definition.steps.size)
        val cancelFlag = AtomicBoolean(false)
        val resumeCount = saved.resumeCount + 1
        synchronized(lifecycleLock) {
            val live = cancels[taskId]
            if (live != null && !live.get()) {
                return JSONObject().put("ok", false).put("error", "Task is already running")
            }
            cancels[taskId] = cancelFlag
            val now = System.currentTimeMillis()
            val resumed = TaskRun(
                definition = saved.definition,
                status = TaskStatus.RUNNING,
                currentIndex = startAt,
                completedSteps = startAt,
                attempts = saved.attempts,
                lastMessage = "resuming from step ${startAt + 1}",
                startedAt = saved.startedAt.takeIf { it > 0L } ?: now,
                updatedAt = now,
                resumeCount = resumeCount,
                approvedPlanHash = saved.approvedPlanHash
            )
            active[taskId] = resumed
            completion[taskId] = java.util.concurrent.CountDownLatch(1)
            store.save(resumed)
            executorService.execute {
                runTask(saved.definition, cancelFlag, startAt, saved, approvedPlanHash = saved.approvedPlanHash)
            }
        }
        return JSONObject()
            .put("ok", true)
            .put("taskId", taskId)
            .put("resumedFromStep", startAt + 1)
            .put("progressPercent", saved.progressPercent)
    }

    /** True only when a valid, plan-bound approval exists for this exact plan. */
    private fun planIsApproved(definition: TaskDefinition, approvedPlanHash: String): Boolean {
        if (approvedPlanHash.isBlank()) return false
        if (!requiresPlanApproval(definition)) return false
        val expected = ActionPreviewBuilder.build(definition).fingerprint()
        return approvedPlanHash == expected && PreviewApprovalRegistry.isValid(approvedPlanHash)
    }

    private fun runTask(
        definition: TaskDefinition,
        cancelFlag: AtomicBoolean,
        startAt: Int,
        resumeFrom: TaskRun?,
        approvedPlanHash: String = ""
    ) {
        // The owner's plan approval covers every step of this plan, so the
        // executor does not ask again for the same action step by step.
        val stepExecutor = AndroidStepExecutor(
            context,
            planApproved = planIsApproved(definition, approvedPlanHash),
            cancelled = { cancelFlag.get() }
        )
        val run = engine.run(
            definition = definition,
            executor = object : com.omnicontrol.engine.StepExecutor {
                override fun execute(step: com.omnicontrol.engine.TaskStep): com.omnicontrol.engine.StepOutcome {
                    ScreenCaptureState.taskId = definition.taskId
                    ScreenCaptureState.stepId = step.id
                    val stepStartedAt = System.currentTimeMillis()
                    val outcome = stepExecutor.execute(step)
                    // Real local measurement: no fixed estimate is reported.
                    Diagnostics.performance.record(
                        "step_" + step.kind,
                        (System.currentTimeMillis() - stepStartedAt).coerceAtLeast(1),
                        outcome.ok
                    )
                    return outcome
                }
            },
            cancelled = { cancelFlag.get() },
            onUpdate = { updated ->
                active[definition.taskId] = updated
                OverlayCommandBus.publishStatus(
                    context,
                    if (updated.status == TaskStatus.RUNNING) "WORKING" else updated.status.name,
                    "",
                    title = updated.definition.title,
                    step = (updated.currentIndex + 1).coerceAtMost(updated.definition.steps.size),
                    total = updated.definition.steps.size,
                    percent = updated.progressPercent,
                    error = if (updated.lastFailure.name != "NONE") {
                        updated.lastFailure.name.replace('_', ' ').lowercase()
                    } else ""
                )
            },
            startAt = startAt,
            resumeFrom = resumeFrom,
            approvedPlanHash = approvedPlanHash
        )
        active[definition.taskId] = run
        ScreenCaptureState.taskId = ""
        ScreenCaptureState.stepId = ""
        // Remove only this run's flag; a newer run may have replaced it.
        cancels.remove(definition.taskId, cancelFlag)
        // Wake every waiting task_wait call in the same instant the run ends.
        completion.remove(definition.taskId)?.countDown()
        OverlayCommandBus.publishStatus(
            context,
            if (run.status == TaskStatus.COMPLETED) "DONE" else "ERROR",
            "",
            title = run.definition.title,
            step = run.completedSteps,
            total = run.definition.steps.size,
            percent = run.progressPercent,
            error = if (run.lastFailure.name != "NONE") {
                run.lastFailure.name.replace('_', ' ').lowercase()
            } else ""
        )
        runCatching {
            Diagnostics.log(context).record(
                action = "task",
                durationMs = (run.updatedAt - run.startedAt).coerceAtLeast(0),
                target = run.definition.title.take(80),
                outcome = when (run.status) {
                    TaskStatus.COMPLETED -> ActivityOutcome.SUCCESS
                    TaskStatus.CANCELLED -> ActivityOutcome.CANCELLED
                    else -> ActivityOutcome.FAILURE
                },
                detail = run.lastMessage,
                taskId = run.definition.taskId
            )
        }
    }

    /**
     * Resumes tasks that a restart interrupted, one task at a time and only
     * when [AutoRecoveryPolicy] says it is safe. Returns how many tasks started.
     */
    fun recoverInterrupted(maxResumes: Int = AutoRecoveryPolicy.MAX_RESUMES): Int {
        if (!recovering.compareAndSet(false, true)) return 0
        return try {
            var started = 0
            store.list().forEach { saved ->
                if (AutoRecoveryPolicy.canAutoRecover(saved, maxResumes).eligible) {
                    if (resume(saved.definition.taskId).optBoolean("ok")) started++
                }
            }
            started
        } finally {
            recovering.set(false)
        }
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
        allRuns().forEach { list.put(it.summaryJson()) }
        return JSONObject().put("ok", true).put("tasks", list)
    }

    /** Active in-memory runs only; stored history never counts as active. */
    fun activeCount(): Int = active.values.count { TaskLifecycle.isActive(it.status) }

    fun counts(): JSONObject {
        val runs = allRuns()
        val byStatus = TaskStatus.values().associateWith { status -> runs.count { it.status == status } }
        return JSONObject()
            // Only a live in-memory run is active. A saved PENDING task is
            // resumable, not running.
            .put("active", activeCount())
            .put("resumable", byStatus[TaskStatus.PENDING] ?: 0)
            .put("total", runs.size)
            .put("running", byStatus[TaskStatus.RUNNING] ?: 0)
            .put("pending", byStatus[TaskStatus.PENDING] ?: 0)
            .put("completed", byStatus[TaskStatus.COMPLETED] ?: 0)
            .put("failed", byStatus[TaskStatus.FAILED] ?: 0)
            .put("cancelled", byStatus[TaskStatus.CANCELLED] ?: 0)
    }

    fun cancel(taskId: String): Boolean {
        val flag = cancels[taskId]
        if (flag != null) {
            flag.set(true)
            return true
        }
        val saved = store.load(taskId) ?: return false
        if (TaskLifecycle.isActive(saved.status)) {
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
        cancels.entries.toList().forEach { (taskId, flag) ->
            if (!flag.getAndSet(true)) {
                count++
                active[taskId]?.let { run ->
                    run.status = TaskStatus.CANCELLED
                    run.updatedAt = System.currentTimeMillis()
                }
            }
        }
        return count
    }

    fun emergencyStop() {
        cancelAll()
        ControlSafetyState.setEnabled(context, false)
    }

    /** Durable history merged with the live in-memory state; newest first. */
    fun list(): List<TaskRun> = allRuns()

    private fun allRuns(): List<TaskRun> {
        val byId = LinkedHashMap<String, TaskRun>()
        store.list().forEach { byId[it.definition.taskId] = it }
        active.values.forEach { byId[it.definition.taskId] = it }
        return byId.values.sortedByDescending { it.updatedAt }
    }

    fun definition(taskId: String): TaskDefinition? = store.load(taskId)?.definition
}
