package com.omnicontrol.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Long-task execution core. Android-free and fully unit tested.
 *
 * A task is an ordered list of small steps. Every step runs with its own
 * timeout, retry budget and optional verification (expected text/element or
 * expected screen change). State is saved after every transition so the run
 * can be resumed after a connection loss. There are no fixed second-long
 * sleeps between steps: the next step starts as soon as the previous one is
 * verified, and failures back off with a short bounded delay.
 */
enum class TaskStatus { PENDING, RUNNING, COMPLETED, FAILED, CANCELLED }

data class TaskStep(
    val id: String,
    val kind: String,
    val params: Map<String, String> = emptyMap(),
    val expectElement: String? = null,
    val expectText: String? = null,
    val expectChange: Boolean = false,
    val timeoutMs: Long = 4500L,
    val retries: Int = 1,
    val description: String = ""
) {
    fun param(key: String, fallback: String = ""): String = params[key] ?: fallback
    fun paramDouble(key: String, fallback: Double): Double = params[key]?.toDoubleOrNull() ?: fallback
    fun paramInt(key: String, fallback: Int): Int = params[key]?.toIntOrNull() ?: fallback
    fun paramBool(key: String, fallback: Boolean): Boolean = params[key]?.toBooleanStrictOrNull() ?: fallback

    fun toJson(): JSONObject {
        val p = JSONObject()
        params.forEach { (k, v) -> p.put(k, v) }
        return JSONObject()
            .put("id", id)
            .put("kind", kind)
            .put("params", p)
            .put("expectElement", expectElement ?: JSONObject.NULL)
            .put("expectText", expectText ?: JSONObject.NULL)
            .put("expectChange", expectChange)
            .put("timeoutMs", timeoutMs)
            .put("retries", retries)
            .put("description", description)
    }

    companion object {
        fun fromJson(json: JSONObject): TaskStep {
            val params = LinkedHashMap<String, String>()
            json.optJSONObject("params")?.let { p ->
                p.keys().forEach { key -> params[key] = p.optString(key) }
            }
            return TaskStep(
                id = json.optString("id"),
                kind = json.optString("kind"),
                params = params,
                expectElement = json.optString("expectElement").takeIf { it.isNotBlank() && !json.isNull("expectElement") },
                expectText = json.optString("expectText").takeIf { it.isNotBlank() && !json.isNull("expectText") },
                expectChange = json.optBoolean("expectChange"),
                timeoutMs = json.optLong("timeoutMs", 4500L),
                retries = json.optInt("retries", 1),
                description = json.optString("description")
            )
        }
    }
}

data class TaskDefinition(
    val taskId: String,
    val title: String,
    val steps: List<TaskStep>
) {
    fun toJson(): JSONObject {
        val array = JSONArray()
        steps.forEach { array.put(it.toJson()) }
        return JSONObject().put("taskId", taskId).put("title", title).put("steps", array)
    }

    companion object {
        fun fromJson(json: JSONObject): TaskDefinition {
            val steps = mutableListOf<TaskStep>()
            json.optJSONArray("steps")?.let { array ->
                for (i in 0 until array.length()) {
                    array.optJSONObject(i)?.let { steps.add(TaskStep.fromJson(it)) }
                }
            }
            return TaskDefinition(
                taskId = json.optString("taskId"),
                title = json.optString("title"),
                steps = steps
            )
        }
    }
}

data class StepOutcome(
    val ok: Boolean,
    val message: String = "",
    val failure: FailureKind = FailureKind.NONE,
    val screenChanged: Boolean? = null,
    val data: JSONObject? = null
) {
    companion object {
        fun success(message: String, screenChanged: Boolean? = null, data: JSONObject? = null) =
            StepOutcome(true, message, FailureKind.NONE, screenChanged, data)

        fun failure(kind: FailureKind, message: String = FailureText.describe(kind)) =
            StepOutcome(false, message, kind)
    }
}

interface StepExecutor {
    /** Runs one step and reports whether it succeeded, including verification. */
    fun execute(step: TaskStep): StepOutcome
}

interface TaskStateStore {
    fun save(run: TaskRun)
    fun load(taskId: String): TaskRun?
    fun remove(taskId: String)
    fun list(): List<TaskRun>
}

data class TaskRun(
    val definition: TaskDefinition,
    var status: TaskStatus = TaskStatus.PENDING,
    var currentIndex: Int = 0,
    var completedSteps: Int = 0,
    var attempts: Int = 0,
    var lastMessage: String = "",
    var lastFailure: FailureKind = FailureKind.NONE,
    var startedAt: Long = 0L,
    var updatedAt: Long = 0L,
    /** How many times a saved run was resumed. Bounds automatic recovery. */
    var resumeCount: Int = 0,
    /** Plan fingerprint approved on the phone before this run started. */
    var approvedPlanHash: String = ""
) {
    val progressPercent: Int
        get() = if (definition.steps.isEmpty()) 100
        else ((completedSteps * 100) / definition.steps.size).coerceIn(0, 100)

    val currentStep: TaskStep?
        get() = definition.steps.getOrNull(currentIndex)

    fun toJson(): JSONObject = JSONObject()
        .put("definition", definition.toJson())
        .put("status", status.name)
        .put("currentIndex", currentIndex)
        .put("completedSteps", completedSteps)
        .put("attempts", attempts)
        .put("lastMessage", lastMessage)
        .put("lastFailure", lastFailure.name)
        .put("startedAt", startedAt)
        .put("updatedAt", updatedAt)
        .put("resumeCount", resumeCount)
        .put("approvedPlanHash", approvedPlanHash)

    fun summaryJson(): JSONObject = JSONObject()
        .put("taskId", definition.taskId)
        .put("title", definition.title)
        .put("status", status.name)
        .put("progressPercent", progressPercent)
        .put("completedSteps", completedSteps)
        .put("totalSteps", definition.steps.size)
        .put("currentStepIndex", currentIndex)
        .put("currentStepId", currentStep?.id ?: JSONObject.NULL)
        .put("currentStepKind", currentStep?.kind ?: JSONObject.NULL)
        .put("currentStepDescription", currentStep?.description ?: JSONObject.NULL)
        .put("attempts", attempts)
        .put("lastMessage", lastMessage)
        .put("lastFailure", lastFailure.name)
        .put("lastFailureReason", FailureText.describe(lastFailure))
        .put("startedAt", startedAt)
        .put("updatedAt", updatedAt)
        .put("resumeCount", resumeCount)

    companion object {
        fun fromJson(json: JSONObject): TaskRun {
            val definition = TaskDefinition.fromJson(json.optJSONObject("definition") ?: JSONObject())
            return TaskRun(
                definition = definition,
                status = runCatching { TaskStatus.valueOf(json.optString("status", "PENDING")) }
                    .getOrDefault(TaskStatus.PENDING),
                currentIndex = json.optInt("currentIndex"),
                completedSteps = json.optInt("completedSteps"),
                attempts = json.optInt("attempts"),
                lastMessage = json.optString("lastMessage"),
                lastFailure = runCatching { FailureKind.valueOf(json.optString("lastFailure", "NONE")) }
                    .getOrDefault(FailureKind.NONE),
                startedAt = json.optLong("startedAt"),
                updatedAt = json.optLong("updatedAt"),
                resumeCount = json.optInt("resumeCount"),
                approvedPlanHash = json.optString("approvedPlanHash")
            )
        }
    }
}

/**
 * Lifecycle rules shared by the task manager, device status and tests.
 *
 * A task is "active" only while it is pending or running. Completed, failed and
 * cancelled tasks are history and must not be counted as active work.
 */
object TaskLifecycle {
    fun isActive(status: TaskStatus): Boolean =
        status == TaskStatus.PENDING || status == TaskStatus.RUNNING

    fun activeCount(runs: Iterable<TaskRun>): Int = runs.count { isActive(it.status) }

    /**
     * A task saved as running while no thread owns it was interrupted by an app
     * restart. Mark it pending so it can be resumed and is not reported active.
     */
    fun markInterrupted(run: TaskRun, now: Long): Boolean {
        if (run.status != TaskStatus.RUNNING && run.status != TaskStatus.PENDING) return false
        run.status = TaskStatus.PENDING
        run.lastMessage = "interrupted; resume continues from step ${run.currentIndex + 1}"
        run.updatedAt = now
        return true
    }
}

class TaskEngine(
    private val store: TaskStateStore,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    fun run(
        definition: TaskDefinition,
        executor: StepExecutor,
        cancelled: () -> Boolean = { false },
        onUpdate: (TaskRun) -> Unit = {},
        startAt: Int = 0,
        resumeFrom: TaskRun? = null,
        approvedPlanHash: String = resumeFrom?.approvedPlanHash.orEmpty()
    ): TaskRun {
        // Resuming never repeats completed steps: start at the first unfinished
        // step, keeping the attempt count and start time of the saved run.
        val completed = resumeFrom?.completedSteps?.coerceIn(0, definition.steps.size)
        val start = maxOf(startAt.coerceIn(0, definition.steps.size), completed ?: 0)
        val run = TaskRun(
            definition = definition,
            status = TaskStatus.RUNNING,
            currentIndex = start,
            completedSteps = start,
            attempts = resumeFrom?.attempts ?: 0,
            startedAt = resumeFrom?.startedAt?.takeIf { it > 0L } ?: clock(),
            updatedAt = clock(),
            approvedPlanHash = approvedPlanHash
        )
        store.save(run)
        onUpdate(run)

        if (definition.steps.isEmpty() || start >= definition.steps.size) {
            return finish(run, TaskStatus.COMPLETED, "task completed", onUpdate)
        }

        // Consecutive plain gestures run in one batch window: state is still
        // saved after each step for resume, but the overlay/broadcast update is
        // sent once per batch instead of once per tap.
        val pending = definition.steps.drop(start)
        val batches = ActionBatcher.batches(pending)
        var index = start
        for (batch in batches) {
            batch.forEachIndexed { offset, step ->
                if (cancelled()) return finish(run, TaskStatus.CANCELLED, "cancelled before step ${step.id}", onUpdate)
                run.currentIndex = index
                run.lastFailure = FailureKind.NONE
                run.lastMessage = "running ${step.id}"
                store.save(run)
                if (offset == 0) onUpdate(run)

                var attempt = 0
                var outcome = StepOutcome.failure(FailureKind.UNKNOWN, "step did not run")
                var verified = false
                while (attempt <= step.retries) {
                    if (cancelled()) return finish(run, TaskStatus.CANCELLED, "cancelled during step ${step.id}", onUpdate)
                    run.attempts += 1
                    outcome = runCatching { executor.execute(step) }.getOrElse { error ->
                        StepOutcome.failure(
                            FailureKind.UNKNOWN,
                            "step ${step.id} threw: ${error.message ?: error.javaClass.simpleName}"
                        )
                    }
                    if (outcome.ok) {
                        verified = true
                        break
                    }
                    if (outcome.failure == FailureKind.CANCELLED) {
                        return finish(run, TaskStatus.CANCELLED, "cancelled during step ${step.id}", onUpdate)
                    }
                    attempt += 1
                    run.lastFailure = outcome.failure
                    run.lastMessage = outcome.message.ifBlank { FailureText.describe(outcome.failure) }
                    if (attempt > step.retries) break
                    val plan = RecoveryPlanner.plan(outcome.failure, attempt, step.retries)
                    if (plan.giveUp) break
                    if (plan.delayMs > 0) sleeper(plan.delayMs)
                }

                run.updatedAt = clock()
                if (!verified) {
                    run.lastFailure = outcome.failure
                    run.lastMessage = "step ${step.id} failed: " +
                        (outcome.message.ifBlank { FailureText.describe(outcome.failure) })
                    return finish(run, TaskStatus.FAILED, run.lastMessage, onUpdate)
                }

                run.completedSteps = index + 1
                run.lastMessage = outcome.message.ifBlank { "step ${step.id} ok" }
                run.lastFailure = FailureKind.NONE
                store.save(run)
                if (offset == batch.lastIndex) onUpdate(run)
                index += 1
            }
        }

        // A cancel that arrived during the last step still wins: the owner
        // must never see COMPLETED for a run they stopped.
        if (cancelled()) return finish(run, TaskStatus.CANCELLED, "cancelled after the last step", onUpdate)
        return finish(run, TaskStatus.COMPLETED, "task completed", onUpdate)
    }

    private fun finish(run: TaskRun, status: TaskStatus, message: String, onUpdate: (TaskRun) -> Unit): TaskRun {
        run.status = status
        run.lastMessage = message
        run.updatedAt = clock()
        store.save(run)
        onUpdate(run)
        return run
    }
}
