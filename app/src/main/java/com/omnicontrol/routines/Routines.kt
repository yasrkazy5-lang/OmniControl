package com.omnicontrol.routines

import com.omnicontrol.engine.TaskDefinition
import com.omnicontrol.engine.TaskStep
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A saved, reusable sequence of task steps. */
data class Routine(
    val id: String,
    val name: String,
    val description: String = "",
    val steps: List<TaskStep>,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    fun toDefinition(taskId: String): TaskDefinition = TaskDefinition(
        taskId = taskId,
        title = name.ifBlank { "Routine" },
        steps = steps
    )

    fun toJson(): JSONObject {
        val array = JSONArray()
        steps.forEach { array.put(it.toJson()) }
        return JSONObject()
            .put("id", id)
            .put("name", name)
            .put("description", description)
            .put("steps", array)
            .put("createdAt", createdAt)
            .put("updatedAt", updatedAt)
    }

    companion object {
        fun fromJson(json: JSONObject): Routine {
            val steps = mutableListOf<TaskStep>()
            json.optJSONArray("steps")?.let { array ->
                for (index in 0 until array.length()) {
                    array.optJSONObject(index)?.let { steps.add(TaskStep.fromJson(it)) }
                }
            }
            return Routine(
                id = json.optString("id"),
                name = json.optString("name"),
                description = json.optString("description"),
                steps = steps,
                createdAt = json.optLong("createdAt"),
                updatedAt = json.optLong("updatedAt")
            )
        }
    }
}

object RoutineValidator {
    const val MAX_STEPS = 40
    const val MAX_NAME = 80

    val supportedKinds = setOf(
        "launch_app", "tap", "tap_element", "long_press", "double_tap", "swipe", "scroll",
        "type_text", "press_key", "back", "home", "recents", "notifications", "wait",
        "wait_change", "wait_element", "verify_element", "verify_text", "screenshot",
        "snapshot", "ocr", "understand_screen"
    )

    fun validate(name: String, steps: List<TaskStep>): List<String> {
        val errors = mutableListOf<String>()
        if (name.isBlank()) errors.add("A routine name is required")
        if (name.length > MAX_NAME) errors.add("The name must be at most $MAX_NAME characters")
        if (steps.isEmpty()) errors.add("A routine needs at least one step")
        if (steps.size > MAX_STEPS) errors.add("A routine can have at most $MAX_STEPS steps")
        steps.forEachIndexed { index, step ->
            if (step.kind !in supportedKinds) {
                errors.add("Step ${index + 1} has an unsupported kind '${step.kind}'")
            }
        }
        return errors
    }

    fun hasSensitiveSteps(steps: List<TaskStep>): Boolean = steps.any { step ->
        step.paramBool("sensitive", false) ||
            (step.kind == "type_text" && step.paramBool("submit", false))
    }
}

/**
 * Pure step-level editing for routines. Every function returns a new list and
 * renumbers step ids, so stored routines always have stable unique ids.
 * The UI calls only these functions, and the JVM tests cover each operation.
 */
object RoutineEditing {
    fun add(steps: List<TaskStep>, step: TaskStep): List<TaskStep> =
        renumber(steps + step.copy(id = ""))

    fun update(steps: List<TaskStep>, index: Int, step: TaskStep): List<TaskStep> {
        if (index !in steps.indices) return steps
        return renumber(steps.toMutableList().also { it[index] = step.copy(id = "") })
    }

    fun remove(steps: List<TaskStep>, index: Int): List<TaskStep> {
        if (index !in steps.indices) return steps
        return renumber(steps.filterIndexed { i, _ -> i != index })
    }

    fun moveUp(steps: List<TaskStep>, index: Int): List<TaskStep> = move(steps, index, index - 1)

    fun moveDown(steps: List<TaskStep>, index: Int): List<TaskStep> = move(steps, index, index + 1)

    fun move(steps: List<TaskStep>, from: Int, to: Int): List<TaskStep> {
        if (from !in steps.indices || to !in steps.indices || from == to) return steps
        val mutable = steps.toMutableList()
        val item = mutable.removeAt(from)
        mutable.add(to, item)
        return renumber(mutable)
    }

    /** Gives every step a sequential id (s1, s2, ...) without touching data. */
    fun renumber(steps: List<TaskStep>): List<TaskStep> =
        steps.mapIndexed { index, step -> step.copy(id = "s${index + 1}") }

    /** Errors that must stop a save or a run, with the step number when known. */
    fun validate(name: String, steps: List<TaskStep>): List<String> {
        val errors = RoutineValidator.validate(name, steps).toMutableList()
        val ids = steps.map { it.id }
        if (ids.distinct().size != ids.size) errors.add("Every step needs a unique id")
        steps.forEachIndexed { index, step ->
            if (step.kind == "tap_element" && step.param("elementId").isBlank() && step.param("text").isBlank()) {
                errors.add("Step ${index + 1} needs a label or an element id")
            }
            if (step.kind == "type_text" && step.param("text").isBlank()) {
                errors.add("Step ${index + 1} needs text")
            }
            if (step.kind == "launch_app" && !step.param("packageName").matches(Regex("[A-Za-z0-9_.]+"))) {
                errors.add("Step ${index + 1} needs a valid package name")
            }
        }
        return errors
    }
}

/** Durable routine storage in app-private files. */
class FileRoutineStore(private val file: File) {
    private val lock = Any()

    fun list(): List<Routine> = synchronized(lock) {
        runCatching {
            if (!file.exists()) return emptyList()
            val array = JSONObject(file.readText()).optJSONArray("routines") ?: JSONArray()
            (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { Routine.fromJson(it) }
            }.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    fun save(routine: Routine): Boolean = synchronized(lock) {
        if (RoutineValidator.validate(routine.name, routine.steps).isNotEmpty()) return false
        runCatching {
            val routines = list().filterNot { it.id == routine.id }.toMutableList()
            routines.add(0, routine)
            write(routines)
            true
        }.getOrDefault(false)
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        runCatching {
            val routines = list()
            if (routines.none { it.id == id }) return false
            write(routines.filterNot { it.id == id })
            true
        }.getOrDefault(false)
    }

    private fun write(routines: List<Routine>) {
        file.parentFile?.mkdirs()
        val array = JSONArray()
        routines.forEach { array.put(it.toJson()) }
        file.writeText(JSONObject().put("routines", array).toString())
    }
}
