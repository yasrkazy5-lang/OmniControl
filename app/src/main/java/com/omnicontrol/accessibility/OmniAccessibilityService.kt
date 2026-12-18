package com.omnicontrol.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class OmniAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        AccessibilityController.attach(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screen inspection and action routing are handled by explicit MCP tools.
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        AccessibilityController.detach(this)
        super.onDestroy()
    }

    internal fun dispatchTap(x: Float, y: Float, callback: (Boolean) -> Unit) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 90))
            .build()
        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    callback(true)
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    callback(false)
                }
            },
            null
        )
        if (!accepted) callback(false)
    }

    internal fun visibleScreenSnapshot(): String {
        val root = rootInActiveWindow ?: return "No active accessibility window"
        val output = StringBuilder()
        val bounds = Rect()
        var visited = 0
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || visited >= 300 || output.length >= 14000) return
            visited++
            node.getBoundsInScreen(bounds)
            val label = listOfNotNull(
                node.text?.toString()?.takeIf { it.isNotBlank() },
                node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
            ).distinct().joinToString(" / ").take(180)
            if (label.isNotBlank() || node.isClickable || node.isEditable) {
                output.append("  ".repeat(depth.coerceAtMost(8)))
                    .append(if (node.isClickable) "[CLICK] " else "")
                    .append(if (node.isEditable) "[EDIT] " else "")
                    .append(label.ifBlank { node.className?.toString() ?: "element" })
                    .append(" | bounds=")
                    .append(bounds.flattenToString())
                    .append(10.toChar())
            }
            for (index in 0 until node.childCount) walk(node.getChild(index), depth + 1)
        }
        walk(root, 0)
        return "SCREEN " + resources.displayMetrics.widthPixels + "x" +
            resources.displayMetrics.heightPixels + "\n" + output.toString().take(15000)
    }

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

    internal fun setFocusedText(text: String): Boolean {
        val node = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        if (node.isPassword) return false
        return node.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        )
    }

    internal fun launchBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
}
