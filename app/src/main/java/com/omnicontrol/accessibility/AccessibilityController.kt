package com.omnicontrol.accessibility

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.omnicontrol.engine.Gestures
import com.omnicontrol.engine.ScreenSnapshot
import com.omnicontrol.engine.TextEngine
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe entry point to the accessibility service.
 *
 * Every call is posted to the main thread and bounded by a timeout, so an
 * unresponsive app never blocks the MCP server for long.
 *
 * Rule: never wait for a gesture callback *on* the main thread. Gesture
 * callbacks are delivered on the main thread, so waiting there deadlocks until
 * the timeout and made swipe/scroll/double-tap fail on real devices.
 */
object AccessibilityController {
    private const val TAG = "OmniControlA11y"
    @Volatile private var service: OmniAccessibilityService? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    internal fun attach(instance: OmniAccessibilityService) {
        service = instance
    }

    internal fun detach(instance: OmniAccessibilityService) {
        if (service === instance) service = null
    }

    fun isConnected(): Boolean = service != null

    fun changeToken(): Long = service?.changeToken() ?: 0L

    fun lastEventAgeMs(): Long {
        val active = service ?: return Long.MAX_VALUE
        val at = active.lastEventAtMs()
        return if (at <= 0L) Long.MAX_VALUE else SystemClock.uptimeMillis() - at
    }

    /** Runs [block] on the main thread and waits for it on the calling thread. */
    private fun <T> withService(timeoutMs: Long, fallback: T, block: (OmniAccessibilityService) -> T): T {
        val active = service ?: return fallback
        val latch = CountDownLatch(1)
        var result: T = fallback
        mainHandler.post {
            result = runCatching { block(active) }.getOrElse {
                Log.w(TAG, "accessibility call failed: ${it.message}")
                fallback
            }
            latch.countDown()
        }
        return runCatching {
            if (latch.await(timeoutMs, TimeUnit.MILLISECONDS)) result else fallback
        }.getOrElse { fallback }
    }

    /**
     * Posts a gesture dispatch to the main thread and waits for its result on
     * the calling thread. This is the only correct way to await a gesture.
     */
    private fun dispatchAndAwait(
        timeoutMs: Long,
        block: (OmniAccessibilityService, (Boolean) -> Unit) -> Boolean
    ): Boolean {
        val active = service ?: return false
        val latch = CountDownLatch(1)
        val completed = AtomicBoolean(false)
        mainHandler.post {
            val accepted = runCatching {
                block(active) { ok ->
                    completed.set(ok)
                    latch.countDown()
                }
            }.getOrElse {
                Log.w(TAG, "gesture dispatch threw: ${it.message}")
                false
            }
            if (!accepted) {
                completed.set(false)
                latch.countDown()
            }
        }
        val finished = runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!finished) Log.w(TAG, "gesture callback timed out after ${timeoutMs}ms")
        return finished && completed.get()
    }

    /**
     * Waits for the accessibility change counter to advance. Used to report
     * whether a gesture had a visible effect instead of claiming success from
     * the dispatch alone. Safe to call from a worker thread.
     */
    fun awaitScreenChange(tokenBefore: Long, timeoutMs: Long = 700L): Boolean {
        if (service == null) return false
        val deadline = SystemClock.uptimeMillis() + timeoutMs.coerceIn(0L, 3000L)
        while (SystemClock.uptimeMillis() < deadline) {
            if (changeToken() != tokenBefore) return true
            runCatching { Thread.sleep(40) }
        }
        return changeToken() != tokenBefore
    }

    fun snapshot(): ScreenSnapshot? = withService(4000L, null) { it.captureSnapshot() }

    fun readScreen(): String {
        if (service == null) return "Accessibility service is not connected"
        return withService(4000L, "Screen read timed out") { it.legacyTextSnapshot() }
    }

    fun tap(normalizedX: Double, normalizedY: Double, width: Int, height: Int): Boolean {
        val x = (Gestures.clampUnit(normalizedX) * width).toFloat()
        val y = (Gestures.clampUnit(normalizedY) * height).toFloat()
        if (width <= 0 || height <= 0) return false
        return dispatchAndAwait(4000L) { active, callback ->
            active.dispatchTap(x, y, callback)
            true
        }
    }

    fun longPress(normalizedX: Double, normalizedY: Double, width: Int, height: Int, durationMs: Long): Boolean {
        val x = (Gestures.clampUnit(normalizedX) * width).toFloat()
        val y = (Gestures.clampUnit(normalizedY) * height).toFloat()
        if (width <= 0 || height <= 0) return false
        return dispatchAndAwait(5000L) { active, callback ->
            active.dispatchLongPress(x, y, durationMs, callback)
            true
        }
    }

    fun doubleTap(normalizedX: Double, normalizedY: Double, width: Int, height: Int): Boolean {
        val x = (Gestures.clampUnit(normalizedX) * width).toFloat()
        val y = (Gestures.clampUnit(normalizedY) * height).toFloat()
        if (width <= 0 || height <= 0) return false
        return dispatchAndAwait(5000L) { active, callback ->
            active.dispatchDoubleTap(x, y, callback)
            true
        }
    }

    fun swipe(
        startX: Double,
        startY: Double,
        endX: Double,
        endY: Double,
        width: Int,
        height: Int,
        durationMs: Long
    ): Boolean {
        if (width <= 0 || height <= 0) return false
        val points = Gestures.toPixels(startX.toFloat(), startY.toFloat(), endX.toFloat(), endY.toFloat(), width, height)
        return dispatchAndAwait(5000L) { active, callback ->
            active.dispatchSwipe(points[0], points[1], points[2], points[3], durationMs, callback)
            true
        }
    }

    fun scroll(direction: String, amount: Double, width: Int, height: Int): Boolean {
        val path = Gestures.scrollPath(direction, amount) ?: return false
        return swipe(
            path[0].toDouble(), path[1].toDouble(), path[2].toDouble(), path[3].toDouble(),
            width, height, Gestures.DEFAULT_SWIPE_MS
        )
    }

    private data class NodeTarget(val clicked: Boolean, val normalizedX: Double, val normalizedY: Double)

    /**
     * Clicks the element with this accessibility id; falls back to its center
     * point. The node is resolved on the main thread, but the tap gesture is
     * awaited on the calling thread.
     */
    fun tapElementById(id: String): Boolean {
        val target = withService(3000L, null as NodeTarget?) { active ->
            val node = active.findNodeById(id) ?: return@withService null
            if (active.clickNode(node)) return@withService NodeTarget(true, 0.0, 0.0)
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.isEmpty) return@withService null
            val metrics = active.resources.displayMetrics
            if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0) return@withService null
            NodeTarget(
                clicked = false,
                normalizedX = bounds.exactCenterX().toDouble() / metrics.widthPixels,
                normalizedY = bounds.exactCenterY().toDouble() / metrics.heightPixels
            )
        } ?: return false
        if (target.clicked) return true
        val metrics = withService(2000L, null as IntArray?) {
            intArrayOf(it.resources.displayMetrics.widthPixels, it.resources.displayMetrics.heightPixels)
        } ?: return false
        return tap(target.normalizedX, target.normalizedY, metrics[0], metrics[1])
    }

    fun tapText(query: String, exact: Boolean = false): Boolean {
        val snapshot = snapshot() ?: return false
        val element = snapshot.findElement(query, exact, requireClickable = true)
            ?: snapshot.findElement(query, exact) ?: return false
        return tap(
            element.centerX.toDouble() / snapshot.width.coerceAtLeast(1),
            element.centerY.toDouble() / snapshot.height.coerceAtLeast(1),
            snapshot.width, snapshot.height
        )
    }

    fun isSensitiveTarget(x: Double, y: Double, width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        return withService(2000L, false) {
            it.isSensitiveTarget(
                (Gestures.clampUnit(x) * width).toFloat(),
                (Gestures.clampUnit(y) * height).toFloat()
            )
        }
    }

    fun setFocusedText(text: String, clear: Boolean = false): Boolean = withService(3000L, false) {
        it.setFocusedText(text.take(TextEngine.MAX_LENGTH), clear)
    }

    fun typeIntoField(id: String, text: String, clear: Boolean): Boolean = withService(3000L, false) {
        it.typeIntoField(id, text.take(TextEngine.MAX_LENGTH), clear)
    }

    fun pressKey(key: String): Boolean = withService(3000L, false) { it.pressKey(key) }

    fun goBack(): Boolean = withService(2000L, false) { it.launchBack() }

    fun goHome(): Boolean = withService(2000L, false) { it.performHome() }

    fun openRecents(): Boolean = withService(2000L, false) { it.performRecents() }

    fun openNotifications(): Boolean = withService(2000L, false) { it.performNotificationShade() }

    fun focusedFieldId(): String? {
        val snapshot = snapshot() ?: return null
        return snapshot.editableField()?.id
    }
}
