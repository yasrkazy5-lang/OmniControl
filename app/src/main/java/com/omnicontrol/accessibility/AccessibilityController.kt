package com.omnicontrol.accessibility

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object AccessibilityController {
    @Volatile private var service: OmniAccessibilityService? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    internal fun attach(instance: OmniAccessibilityService) {
        service = instance
    }

    internal fun detach(instance: OmniAccessibilityService) {
        if (service === instance) service = null
    }

    fun isConnected(): Boolean = service != null

    fun tap(normalizedX: Double, normalizedY: Double, width: Int, height: Int): Boolean {
        val active = service ?: return false
        val latch = CountDownLatch(1)
        val result = AtomicBoolean(false)
        mainHandler.post {
            active.dispatchTap(
                (normalizedX.coerceIn(0.0, 1.0) * width).toFloat(),
                (normalizedY.coerceIn(0.0, 1.0) * height).toFloat()
            ) {
                result.set(it)
                latch.countDown()
            }
        }
        return latch.await(3, TimeUnit.SECONDS) && result.get()
    }

    fun readScreen(): String {
        val active = service ?: return "Accessibility service is not connected"
        val latch = CountDownLatch(1)
        val result = arrayOf("Screen read timed out")
        mainHandler.post {
            result[0] = active.visibleScreenSnapshot()
            latch.countDown()
        }
        return if (latch.await(3, TimeUnit.SECONDS)) result[0] else "Screen read timed out"
    }

    fun isSensitiveTarget(x: Double, y: Double, width: Int, height: Int): Boolean {
        val active = service ?: return false
        val latch = CountDownLatch(1)
        val result = AtomicBoolean(false)
        mainHandler.post {
            result.set(active.isSensitiveTarget(
                (x.coerceIn(0.0, 1.0) * width).toFloat(),
                (y.coerceIn(0.0, 1.0) * height).toFloat()
            ))
            latch.countDown()
        }
        return latch.await(2, TimeUnit.SECONDS) && result.get()
    }

    fun setFocusedText(text: String): Boolean {
        val active = service ?: return false
        val latch = CountDownLatch(1)
        val result = AtomicBoolean(false)
        mainHandler.post {
            result.set(active.setFocusedText(text.take(2000)))
            latch.countDown()
        }
        return latch.await(2, TimeUnit.SECONDS) && result.get()
    }

    fun goBack(): Boolean {
        val active = service ?: return false
        val latch = CountDownLatch(1)
        val result = AtomicBoolean(false)
        mainHandler.post {
            result.set(active.launchBack())
            latch.countDown()
        }
        return latch.await(2, TimeUnit.SECONDS) && result.get()
    }
}
