package com.omnicontrol.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Smart Screen Understanding.
 *
 * This turns the raw accessibility element list into a semantic reading of the
 * screen: which app and screen it is, what kind of screen it is, the dialogs on
 * top, the primary and navigation actions, the input fields, the risks and a
 * small set of concrete next actions with exact element ids.
 *
 * It is Android-free and unit tested, so the MCP client sees the same reading
 * the app computes. It never exposes typed text from password fields and never
 * invents an element that is not on screen.
 */
enum class ScreenKind { HOME, APP, FORM, LIST, DIALOG, PERMISSION, KEYBOARD, LOCKED, EMPTY, UNKNOWN }

/** One actionable element with the role the reading assigned to it. */
data class InsightAction(
    val elementId: String,
    val label: String,
    val role: String,
    val sensitive: Boolean
) {
    fun toJson(): JSONObject = JSONObject()
        .put("elementId", elementId)
        .put("label", label)
        .put("role", role)
        .put("sensitive", sensitive)
}

data class ScreenInsight(
    val appPackage: String,
    val appName: String,
    val title: String,
    val kind: ScreenKind,
    val dialogs: List<String>,
    val actions: List<InsightAction>,
    val inputs: List<InsightAction>,
    val risks: List<String>,
    val suggestions: List<String>,
    val elementCount: Int,
    val confidence: Int,
    val fingerprint: String
) {
    fun summary(): String = buildString {
        append(kind.name.lowercase().replace('_', ' '))
        if (title.isNotBlank()) append(": ").append(title)
        append(" (").append(elementCount).append(" elements")
        if (dialogs.isNotEmpty()) append(", ").append(dialogs.size).append(" dialog(s)")
        if (risks.isNotEmpty()) append(", ").append(risks.size).append(" risk(s)")
        append(")")
    }

    fun toJson(): JSONObject {
        val actionArray = JSONArray()
        actions.forEach { actionArray.put(it.toJson()) }
        val inputArray = JSONArray()
        inputs.forEach { inputArray.put(it.toJson()) }
        return JSONObject()
            .put("appPackage", appPackage)
            .put("appName", appName)
            .put("title", title)
            .put("kind", kind.name)
            .put("summary", summary())
            .put("dialogs", JSONArray(dialogs))
            .put("actions", actionArray)
            .put("inputs", inputArray)
            .put("risks", JSONArray(risks))
            .put("suggestions", JSONArray(suggestions))
            .put("elementCount", elementCount)
            .put("confidence", confidence)
            .put("fingerprint", fingerprint)
    }
}

object ScreenUnderstanding {
    private const val MAX_ACTIONS = 20
    private const val MAX_INPUTS = 10

    private val destructiveWords = listOf(
        "delete", "remove", "discard", "erase", "reset", "uninstall", "log out", "logout",
        "sign out", "block", "report", "cancel order",
        "حذف", "مسح", "إزالة"
    )
    private val sensitiveWords = listOf(
        "send", "post", "publish", "buy", "purchase", "pay", "confirm", "submit", "book",
        "transfer", "donate", "order", "subscribe",
        "إرسال", "ارسال", "نشر", "شراء", "دفع", "تأكيد", "تاكيد", "طلب"
    )
    private val positiveWords = listOf(
        "ok", "okay", "done", "save", "continue", "next", "finish", "allow", "accept",
        "sign in", "log in", "login", "search", "start", "play", "agree", "got it",
        "متابعة", "حفظ", "موافق", "موافق"
    )
    private val navigationWords = listOf(
        "back", "cancel", "close", "dismiss", "skip", "later", "not now", "no thanks",
        "menu", "settings", "profile", "إلغاء", "رجوع", "تخطي"
    )
    private val permissionWords = listOf(
        "allow", "permission", "access", "while using the app", "only this time", "deny",
        "سماح", "صلاحية", "الوصول"
    )

    fun analyze(snapshot: ScreenSnapshot): ScreenInsight {
        val visible = snapshot.elements.filter { it.visible && it.enabled }
        val dialogs = snapshot.popups.map { it.take(120) }
        val title = detectTitle(snapshot, visible)
        val inputs = visible.filter { it.editable }
            .take(MAX_INPUTS)
            .map { field ->
                InsightAction(
                    elementId = field.id,
                    label = if (field.password) "password field" else field.label,
                    role = "input",
                    sensitive = field.password
                )
            }
        val actions = visible.filter { it.clickable }
            .map { element ->
                InsightAction(
                    elementId = element.id,
                    label = element.label.take(80),
                    role = roleFor(element.label),
                    sensitive = isSensitiveLabel(element.label)
                )
            }
            .filter { it.label.isNotBlank() }
            .sortedWith(compareBy({ roleRank(it.role) }, { it.label.length }))
            .take(MAX_ACTIONS)

        val kind = detectKind(snapshot, visible, inputs, actions)
        val risks = risksFor(visible, dialogs, actions)
        val suggestions = suggestionsFor(kind, title, inputs, actions, dialogs, visible)
        val confidence = confidenceFor(visible, title, snapshot.windows)

        return ScreenInsight(
            appPackage = snapshot.packageName,
            appName = appLabel(snapshot.packageName),
            title = title,
            kind = kind,
            dialogs = dialogs,
            actions = actions,
            inputs = inputs,
            risks = risks,
            suggestions = suggestions,
            elementCount = visible.size,
            confidence = confidence,
            fingerprint = snapshot.fingerprint()
        )
    }

    /** Turns a package name into a short label without a PackageManager call. */
    fun appLabel(packageName: String): String {
        if (packageName.isBlank()) return ""
        return packageName.substringAfterLast('.')
            .replace('_', ' ')
            .replaceFirstChar { it.uppercase() }
    }

    private fun detectTitle(snapshot: ScreenSnapshot, visible: List<UiElement>): String {
        val dialogWindows = snapshot.windows.filter { it.isDialog }.map { it.windowId }.toSet()
        val candidates = visible.filter {
            it.text.isNotBlank() &&
                it.text.length in 2..60 &&
                !it.editable &&
                it.left < snapshot.width
        }
        // Prefer a short label in the dialog window, then a top-of-screen label.
        return candidates.minWithOrNull(
            compareBy(
                { if (it.windowId in dialogWindows) 0 else 1 },
                { it.depth },
                { it.top }
            )
        )?.text?.take(80)
            ?: snapshot.windowTitle.take(80)
    }

    private fun detectKind(
        snapshot: ScreenSnapshot,
        visible: List<UiElement>,
        inputs: List<InsightAction>,
        actions: List<InsightAction>
    ): ScreenKind {
        if (visible.isEmpty()) return ScreenKind.EMPTY
        if (visible.any { it.password && it.focused }) return ScreenKind.LOCKED
        val dialogText = snapshot.popups.joinToString(" ").lowercase()
        if (dialogText.isNotBlank() && permissionWords.any { dialogText.contains(it) }) {
            return ScreenKind.PERMISSION
        }
        if (snapshot.windows.any { it.isDialog } || snapshot.popups.isNotEmpty()) return ScreenKind.DIALOG
        if (inputs.any { it.role == "input" }) {
            val keyboard = visible.any {
                it.className.contains("Keyboard", ignoreCase = true) ||
                    it.packageName.endsWith("inputmethod")
            }
            return if (keyboard) ScreenKind.KEYBOARD else ScreenKind.FORM
        }
        val scrollable = visible.any {
            it.scrollable || it.className.contains("RecyclerView") || it.className.contains("ListView")
        }
        if (scrollable) return ScreenKind.LIST
        if (snapshot.packageName.contains("launcher") || snapshot.packageName.contains("launcher3")) {
            return ScreenKind.HOME
        }
        if (actions.isEmpty()) return ScreenKind.UNKNOWN
        return ScreenKind.APP
    }

    private fun risksFor(
        visible: List<UiElement>,
        dialogs: List<String>,
        actions: List<InsightAction>
    ): List<String> {
        val risks = mutableListOf<String>()
        if (visible.any { it.password }) risks.add("The screen has a password field. OmniControl will not type into it.")
        if (visible.any { it.password && it.focused }) risks.add("A password field has focus.")
        actions.filter { it.sensitive }.take(5).forEach {
            risks.add("'${it.label}' sends, deletes or confirms something.")
        }
        if (dialogs.isNotEmpty()) risks.add("A dialog is on top and hides the app behind it.")
        return risks.distinct()
    }

    private fun suggestionsFor(
        kind: ScreenKind,
        title: String,
        inputs: List<InsightAction>,
        actions: List<InsightAction>,
        dialogs: List<String>,
        visible: List<UiElement>
    ): List<String> {
        val suggestions = mutableListOf<String>()
        if (kind == ScreenKind.EMPTY) {
            suggestions.add("No accessibility elements are visible. Take a screenshot or use OCR.")
            return suggestions
        }
        if (kind == ScreenKind.LOCKED) {
            suggestions.add("A password field has focus. Ask the phone owner to unlock the screen.")
            return suggestions
        }
        if (dialogs.isNotEmpty()) {
            val primary = actions.firstOrNull { it.role == "primary" }
            if (primary != null) {
                suggestions.add("Review the dialog, then tap '${primary.label}' (element ${primary.elementId}).")
            } else {
                suggestions.add("Review the dialog before you continue.")
            }
        }
        inputs.firstOrNull()?.let {
            suggestions.add("Type into '${it.label}' (element ${it.elementId}).")
        }
        actions.filter { it.role == "primary" }.take(3).forEach {
            suggestions.add("Tap '${it.label}' (element ${it.elementId}).")
        }
        actions.filter { it.role == "action" }.take(2).forEach {
            suggestions.add("Tap '${it.label}' (element ${it.elementId}).")
        }
        if (visible.any { it.scrollable }) {
            suggestions.add("Scroll DOWN to look for more content.")
        }
        if (suggestions.isEmpty()) {
            suggestions.add("No labeled action is visible. Read the screen again after the app settles.")
        }
        return suggestions.take(8)
    }

    private fun confidenceFor(visible: List<UiElement>, title: String, windows: List<WindowInfo>): Int {
        if (visible.isEmpty()) return 0
        var score = 35
        if (visible.size >= 5) score += 20
        if (visible.size >= 20) score += 10
        if (title.isNotBlank()) score += 20
        if (windows.isNotEmpty()) score += 10
        if (visible.any { it.clickable || it.editable }) score += 5
        return score.coerceIn(0, 100)
    }

    fun roleFor(label: String): String {
        val value = label.lowercase()
        if (value.isBlank()) return "action"
        if (destructiveWords.any { value.contains(it) }) return "destructive"
        if (sensitiveWords.any { value.contains(it) }) return "sensitive"
        if (positiveWords.any { value == it || value.contains(it) }) return "primary"
        if (navigationWords.any { value == it || value.contains(it) }) return "navigation"
        return "action"
    }

    fun isSensitiveLabel(label: String): Boolean {
        val value = label.lowercase()
        return destructiveWords.any { value.contains(it) } || sensitiveWords.any { value.contains(it) }
    }

    private fun roleRank(role: String): Int = when (role) {
        "primary" -> 0
        "sensitive" -> 1
        "destructive" -> 2
        "navigation" -> 3
        else -> 4
    }
}
