package com.omnicontrol.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.omnicontrol.engine.Gestures
import com.omnicontrol.engine.KeyCommand
import com.omnicontrol.engine.ScreenSnapshot
import com.omnicontrol.engine.TextEngine
import com.omnicontrol.engine.UiElement
import com.omnicontrol.engine.WindowInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class OmniAccessibilityService : AccessibilityService() {
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Increments on every window/content change the service observes. */
    private val changeCounter = AtomicLong(0L)
    @Volatile private var lastEventAt: Long = 0L
    @Volatile private var lastEventPackage: String = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        AccessibilityController.attach(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Events only mark that the screen changed. Element data is read on demand.
        event ?: return
        changeCounter.incrementAndGet()
        lastEventAt = SystemClock.uptimeMillis()
        event.packageName?.toString()?.let { if (it.isNotBlank()) lastEventPackage = it }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        AccessibilityController.detach(this)
        super.onDestroy()
    }

    internal fun changeToken(): Long = changeCounter.get()
    internal fun lastEventAtMs(): Long = lastEventAt
    internal fun lastEventPackageName(): String = lastEventPackage

    // ---------------------------------------------------------------- reading

    internal fun captureSnapshot(): ScreenSnapshot {
        val metrics = resources.displayMetrics
        val elements = mutableListOf<UiElement>()
        val windowsOut = mutableListOf<WindowInfo>()
        val bounds = Rect()
        var visited = 0
        val activeRoot = rootInActiveWindow
        val activeWindowId = activeRoot?.windowId ?: -1

        val windows = windows?.toList().orEmpty()
        if (windows.isEmpty() && activeRoot != null) {
            windowsOut.add(WindowInfo(
                windowId = activeRoot.windowId,
                packageName = activeRoot.packageName?.toString() ?: "",
                className = activeRoot.className?.toString() ?: "",
                isActive = true
            ))
            collect(activeRoot, 0, elements, bounds) { visited++ }
        } else {
            windows.forEach { window ->
                val root = runCatching { window.root }.getOrNull() ?: return@forEach
                val className = root.className?.toString() ?: ""
                val pkg = root.packageName?.toString() ?: ""
                val isDialog = window.type == AccessibilityWindowInfo.TYPE_SYSTEM ||
                    className.contains("Dialog", ignoreCase = true) ||
                    className.contains("Popup", ignoreCase = true) ||
                    pkg != packageName
                windowsOut.add(WindowInfo(
                    windowId = window.id,
                    packageName = pkg,
                    title = window.title?.toString() ?: "",
                    className = className,
                    isDialog = isDialog,
                    isActive = window.isActive
                ))
                collect(root, 0, elements, bounds) {
                    if (visited < 800) visited++
                }
            }
        }

        val focusedPkg = elements.firstOrNull { it.focused && it.editable }?.packageName
            ?: windowsOut.firstOrNull { it.isActive }?.packageName
            ?: lastEventPackage
            ?: ""
        val title = windowsOut.firstOrNull { it.isActive }?.title
            ?: windowsOut.firstOrNull { it.packageName == focusedPkg }?.title
            ?: ""
        return ScreenSnapshot(
            width = metrics.widthPixels,
            height = metrics.heightPixels,
            packageName = focusedPkg,
            windowTitle = title,
            capturedAt = System.currentTimeMillis(),
            elements = elements,
            windows = windowsOut
        )
    }

    private fun collect(
        root: AccessibilityNodeInfo,
        depth: Int,
        out: MutableList<UiElement>,
        bounds: Rect,
        counter: () -> Unit
    ) {
        fun walk(node: AccessibilityNodeInfo?, d: Int, path: String) {
            node ?: return
            if (out.size >= 700) return
            counter()
            node.getBoundsInScreen(bounds)
            val isPasswordField = node.isPassword
            val label = if (isPasswordField) "" else node.text?.toString().orEmpty()
            val desc = if (isPasswordField) "" else node.contentDescription?.toString().orEmpty()
            if ((label.isNotBlank() || desc.isNotBlank() || node.isClickable || node.isEditable ||
                    node.isScrollable || node.isFocused) && !bounds.isEmpty
            ) {
                out.add(UiElement(
                    id = "${node.windowId}:$path",
                    text = label.take(200),
                    contentDescription = desc.take(200),
                    className = node.className?.toString() ?: "",
                    packageName = node.packageName?.toString() ?: "",
                    left = bounds.left,
                    top = bounds.top,
                    right = bounds.right,
                    bottom = bounds.bottom,
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    password = node.isPassword,
                    focused = node.isFocused,
                    scrollable = node.isScrollable,
                    enabled = node.isEnabled,
                    depth = d,
                    windowId = node.windowId
                ))
            }
            for (index in 0 until node.childCount) {
                walk(node.getChild(index), d + 1, if (path.isEmpty()) "$index" else "$path.$index")
            }
        }
        walk(root, depth, "")
    }

    internal fun legacyTextSnapshot(): String {
        val snapshot = captureSnapshot()
        val out = StringBuilder()
        snapshot.elements.forEach { element ->
            out.append("  ".repeat(element.depth.coerceAtMost(8)))
                .append(if (element.clickable) "[CLICK] " else "")
                .append(if (element.editable) "[EDIT] " else "")
                .append(element.label.take(180))
                .append(" | bounds=[")
                .append(element.left).append(',').append(element.top).append(',')
                .append(element.right).append(',').append(element.bottom).append("]")
                .append(10.toChar())
            if (out.length > 15000) return@forEach
        }
        return "SCREEN ${snapshot.width}x${snapshot.height} ${snapshot.packageName}\n" + out.toString().take(15000)
    }

    internal fun findNodeById(id: String): AccessibilityNodeInfo? {
        val windowId = id.substringBefore(':').toIntOrNull() ?: return null
        val path = id.substringAfter(':', "")
        val windows = windows?.toList().orEmpty()
        val root = windows.firstOrNull { it.id == windowId }?.root ?: rootInActiveWindow ?: return null
        if (path.isEmpty()) return root
        var node = root
        for (part in path.split('.')) {
            val index = part.toIntOrNull() ?: return null
            node = node?.getChild(index) ?: return null
        }
        return node
    }

    // -------------------------------------------------------------- gestures

    private fun dispatchPath(
        path: Path,
        startTimeMs: Long,
        durationMs: Long,
        callback: (Boolean) -> Unit
    ) {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, startTimeMs, durationMs))
            .build()
        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) = callback(true)
                override fun onCancelled(gestureDescription: GestureDescription?) = callback(false)
            },
            null
        )
        if (!accepted) callback(false)
    }

    internal fun dispatchTap(x: Float, y: Float, callback: (Boolean) -> Unit) {
        dispatchPath(Path().apply { moveTo(x, y) }, 0L, Gestures.DEFAULT_TAP_MS, callback)
    }

    internal fun dispatchLongPress(x: Float, y: Float, durationMs: Long, callback: (Boolean) -> Unit) {
        dispatchPath(Path().apply { moveTo(x, y) }, 0L, Gestures.duration(durationMs, Gestures.LONG_PRESS_MS), callback)
    }

    internal fun dispatchDoubleTap(x: Float, y: Float, callback: (Boolean) -> Unit) {
        val first = Path().apply { moveTo(x, y) }
        dispatchPath(first, 0L, Gestures.DEFAULT_TAP_MS) { firstOk ->
            if (!firstOk) {
                callback(false)
                return@dispatchPath
            }
            mainHandler.postDelayed({
                dispatchPath(Path().apply { moveTo(x, y) }, 0L, Gestures.DEFAULT_TAP_MS, callback)
            }, DOUBLE_TAP_GAP_MS)
        }
    }

    internal fun dispatchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long,
        callback: (Boolean) -> Unit
    ) {
        // A zero-length path is not a swipe; report it instead of dispatching a
        // gesture the system may cancel.
        if (Gestures.isTapDistance(startX, startY, endX, endY)) {
            callback(false)
            return
        }
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        dispatchPath(path, 0L, Gestures.duration(durationMs, Gestures.DEFAULT_SWIPE_MS), callback)
    }

    internal fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 6) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            current = current.parent
            depth++
        }
        return false
    }

    // -------------------------------------------------------------- keyboard

    internal fun pressKey(key: String): Boolean {
        return when (TextEngine.commandFor(key)) {
            KeyCommand.SUBMIT -> {
                val node = focusedEditable()
                if (node == null) false
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) ||
                        setText(node, (textOf(node) + "\n"))
                } else setText(node, textOf(node) + "\n")
            }
            KeyCommand.DELETE_LAST -> {
                val node = focusedEditable() ?: return false
                val next = TextEngine.deleteLast(textOf(node)) ?: return true
                setText(node, next)
            }
            KeyCommand.NEXT_FIELD -> {
                val node = focusedEditable() ?: return false
                val next = node.focusSearch(AccessibilityNodeInfo.FOCUS_INPUT)
                next?.performAction(AccessibilityNodeInfo.ACTION_FOCUS) == true ||
                    node.performAction(AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY)
            }
            KeyCommand.GLOBAL_BACK -> launchBack()
            KeyCommand.INSERT_SPACE -> {
                val node = focusedEditable() ?: return false
                setText(node, textOf(node) + " ")
            }
            null -> when (key.trim().uppercase()) {
                "BACK" -> launchBack()
                "HOME" -> performGlobalAction(GLOBAL_ACTION_HOME)
                "RECENTS", "OVERVIEW" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                "NOTIFICATIONS" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                else -> false
            }
        }
    }

    internal fun setFocusedText(text: String, clear: Boolean): Boolean {
        val node = focusedEditable() ?: return false
        if (node.isPassword) return false
        return typeInto(node, text, clear)
    }

    internal fun typeIntoField(id: String, text: String, clear: Boolean): Boolean {
        val node = findNodeById(id) ?: return false
        if (!node.isEditable || node.isPassword) return false
        return typeInto(node, text, clear)
    }

    private fun typeInto(node: AccessibilityNodeInfo, text: String, clear: Boolean): Boolean {
        val target = if (clear) text.take(TextEngine.MAX_LENGTH) else (textOf(node) + text).take(TextEngine.MAX_LENGTH)
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (setText(node, target)) return true
        // Fields that ignore ACTION_SET_TEXT (WebView/compose custom views).
        return pasteInto(node, text, clear)
    }

    private fun setText(node: AccessibilityNodeInfo, text: String): Boolean = node.performAction(
        AccessibilityNodeInfo.ACTION_SET_TEXT,
        Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
    )

    private fun pasteInto(node: AccessibilityNodeInfo, text: String, clear: Boolean): Boolean {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        val previous = clipboard.primaryClip
        return try {
            if (clear) {
                node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, textOf(node).length)
                })
            }
            clipboard.setPrimaryClip(ClipData.newPlainText("OmniControl", text))
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) &&
                node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } catch (_: Exception) {
            false
        } finally {
            runCatching { if (previous != null) clipboard.setPrimaryClip(previous) }
        }
    }

    internal fun focusedEditable(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow
        return root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: root?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
    }

    internal fun textOf(node: AccessibilityNodeInfo): String = node.text?.toString() ?: ""

    internal fun launchBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    internal fun performHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    internal fun performRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    internal fun performNotificationShade(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)

    // -------------------------------------------------------------- safety

    internal fun isSensitiveTarget(x: Float, y: Float): Boolean {
        val root = rootInActiveWindow ?: return false
        val bounds = Rect()
        fun inspect(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            node.getBoundsInScreen(bounds)
            val label = "${node.text ?: ""} ${node.contentDescription ?: ""}".lowercase()
            val sensitiveWords = listOf(
                "send", "delete", "remove", "publish", "post", "buy", "purchase", "pay", "confirm",
                "إرسال", "ارسال", "حذف", "نشر", "شراء", "دفع", "تأكيد", "تاكيد"
            )
            if (node.isClickable && bounds.contains(x.toInt(), y.toInt()) && sensitiveWords.any { label.contains(it) }) {
                return true
            }
            for (index in 0 until node.childCount) {
                if (inspect(node.getChild(index))) return true
            }
            return false
        }
        return inspect(root)
    }

    internal fun awaitGesture(block: ((Boolean) -> Unit) -> Unit): Boolean {
        val latch = CountDownLatch(1)
        val result = AtomicBoolean(false)
        block { ok ->
            result.set(ok)
            latch.countDown()
        }
        return latch.await(4, TimeUnit.SECONDS) && result.get()
    }

    companion object {
        // Android recognises a double tap only when the second tap follows
        // quickly. 120ms stays inside the platform's double-tap window.
        private const val DOUBLE_TAP_GAP_MS = 120L
    }
}
