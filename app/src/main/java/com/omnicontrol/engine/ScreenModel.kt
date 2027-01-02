package com.omnicontrol.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Structured, Android-free model of one accessibility screen capture.
 *
 * The accessibility service fills [UiElement]s from window node trees.
 * Everything in this file is plain Kotlin so the JVM unit tests can assert
 * the exact JSON and search behaviour that ChatGPT receives.
 */
data class UiElement(
    val id: String,
    val text: String = "",
    val contentDescription: String = "",
    val className: String = "",
    val packageName: String = "",
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val password: Boolean = false,
    val focused: Boolean = false,
    val scrollable: Boolean = false,
    val enabled: Boolean = true,
    val depth: Int = 0,
    val windowId: Int = 0
) {
    val label: String
        get() = text.ifBlank { contentDescription }.ifBlank { className.ifBlank { "element" } }

    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val visible: Boolean get() = right > left && bottom > top

    fun matches(query: String, exact: Boolean): Boolean {
        if (query.isBlank()) return false
        val q = query.trim()
        fun hit(value: String): Boolean =
            if (exact) value.equals(q, ignoreCase = true)
            else value.contains(q, ignoreCase = true)
        return hit(text) || hit(contentDescription) || (exact && id.equals(q, ignoreCase = true))
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("text", text)
        .put("description", contentDescription)
        .put("class", className)
        .put("package", packageName)
        .put("bounds", JSONObject().put("left", left).put("top", top).put("right", right).put("bottom", bottom))
        .put("center", JSONObject().put("x", centerX).put("y", centerY))
        .put("clickable", clickable)
        .put("editable", editable)
        .put("password", password)
        .put("focused", focused)
        .put("scrollable", scrollable)
        .put("enabled", enabled)
        .put("depth", depth)
        .put("windowId", windowId)

    /** Stable comparison key used by [ScreenDiff]. */
    fun signature(): String = listOf(
        className, text, contentDescription, left, top, right, bottom,
        clickable, editable, focused
    ).joinToString("|")

    companion object {
        fun fromJson(json: JSONObject): UiElement {
            val bounds = json.optJSONObject("bounds") ?: JSONObject()
            return UiElement(
                id = json.optString("id"),
                text = json.optString("text"),
                contentDescription = json.optString("description"),
                className = json.optString("class"),
                packageName = json.optString("package"),
                left = bounds.optInt("left"),
                top = bounds.optInt("top"),
                right = bounds.optInt("right"),
                bottom = bounds.optInt("bottom"),
                clickable = json.optBoolean("clickable"),
                editable = json.optBoolean("editable"),
                password = json.optBoolean("password"),
                focused = json.optBoolean("focused"),
                scrollable = json.optBoolean("scrollable"),
                enabled = json.optBoolean("enabled", true),
                depth = json.optInt("depth"),
                windowId = json.optInt("windowId")
            )
        }
    }
}

/** One accessibility window (the app window plus any dialogs/popups). */
data class WindowInfo(
    val windowId: Int,
    val packageName: String,
    val title: String = "",
    val className: String = "",
    val isDialog: Boolean = false,
    val isActive: Boolean = false
)

data class ScreenSnapshot(
    val width: Int,
    val height: Int,
    val packageName: String = "",
    val windowTitle: String = "",
    val capturedAt: Long = 0L,
    val elements: List<UiElement> = emptyList(),
    val windows: List<WindowInfo> = emptyList(),
    val rotation: Int = 0
) {
    val clickableCount: Int get() = elements.count { it.clickable }
    val editableCount: Int get() = elements.count { it.editable }

    /** Labels of visible dialogs/alerts/popup windows, in window order. */
    val popups: List<String>
        get() = windows.filter { it.isDialog }.map { w ->
            val top = elements.filter { it.windowId == w.windowId }
                .map { it.text.ifBlank { it.contentDescription } }
                .firstOrNull { it.isNotBlank() }
            top ?: w.title.ifBlank { "Dialog" }
        }

    fun findById(id: String): UiElement? = elements.firstOrNull { it.id == id }

    fun findElement(query: String, exact: Boolean = false, requireClickable: Boolean = false): UiElement? {
        val candidates = elements.filter { it.visible && it.enabled && (!requireClickable || it.clickable) }
        return candidates.firstOrNull { it.matches(query, exact) }
            ?: if (!exact) candidates.firstOrNull { it.matches(query, false) } else null
    }

    fun findAll(query: String, exact: Boolean = false): List<UiElement> =
        elements.filter { it.visible && it.matches(query, exact) }

    fun editableField(): UiElement? =
        elements.firstOrNull { it.editable && it.focused && it.visible }
            ?: elements.firstOrNull { it.editable && it.visible }

    /** True when a password field currently holds focus. */
    fun passwordFieldFocused(): Boolean = elements.any { it.editable && it.password && it.focused }

    /** Cheap but stable fingerprint of the visible structure. */
    fun fingerprint(): String {
        val text = buildString {
            append(packageName).append('|').append(width).append('x').append(height)
            elements.forEach { append('#').append(it.signature()) }
        }
        return fnv1a(text)
    }

    fun toJson(includeElements: Boolean = true): JSONObject {
        val json = JSONObject()
            .put("width", width)
            .put("height", height)
            .put("package", packageName)
            .put("windowTitle", windowTitle)
            .put("capturedAt", capturedAt)
            .put("rotation", rotation)
            .put("elementCount", elements.size)
            .put("clickableCount", clickableCount)
            .put("editableCount", editableCount)
            .put("popups", JSONArray(popups))
            .put("fingerprint", fingerprint())
        val windowArray = JSONArray()
        windows.forEach { w ->
            windowArray.put(JSONObject()
                .put("windowId", w.windowId)
                .put("package", w.packageName)
                .put("title", w.title)
                .put("class", w.className)
                .put("dialog", w.isDialog)
                .put("active", w.isActive))
        }
        json.put("windows", windowArray)
        if (includeElements) {
            val array = JSONArray()
            elements.forEach { array.put(it.toJson()) }
            json.put("elements", array)
        }
        return json
    }

    companion object {
        fun fromJson(json: JSONObject): ScreenSnapshot {
            val elements = mutableListOf<UiElement>()
            json.optJSONArray("elements")?.let { array ->
                for (i in 0 until array.length()) {
                    array.optJSONObject(i)?.let { elements.add(UiElement.fromJson(it)) }
                }
            }
            val windows = mutableListOf<WindowInfo>()
            json.optJSONArray("windows")?.let { array ->
                for (i in 0 until array.length()) {
                    val w = array.optJSONObject(i) ?: continue
                    windows.add(WindowInfo(
                        windowId = w.optInt("windowId"),
                        packageName = w.optString("package"),
                        title = w.optString("title"),
                        className = w.optString("class"),
                        isDialog = w.optBoolean("dialog"),
                        isActive = w.optBoolean("active")
                    ))
                }
            }
            return ScreenSnapshot(
                width = json.optInt("width"),
                height = json.optInt("height"),
                packageName = json.optString("package"),
                windowTitle = json.optString("windowTitle"),
                capturedAt = json.optLong("capturedAt"),
                elements = elements,
                windows = windows,
                rotation = json.optInt("rotation")
            )
        }

        fun fnv1a(value: String): String {
            var hash = -0x340d631b7bdddcdbL // 1469598103934665603
            val prime = 1099511628211L
            for (ch in value) {
                hash = hash xor ch.code.toLong()
                hash *= prime
            }
            return java.lang.Long.toHexString(hash)
        }
    }
}
