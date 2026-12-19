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
        "snapshot", "ocr"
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
