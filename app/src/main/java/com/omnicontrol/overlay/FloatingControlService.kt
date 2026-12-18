package com.omnicontrol.overlay

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.omnicontrol.security.PermissionStatus
import com.omnicontrol.showOngoingControlNotification

class FloatingControlService : Service() {
    private lateinit var windowManager: WindowManager
    private var bubble: View? = null
    private var panel: View? = null
    private lateinit var bubbleParams: WindowManager.LayoutParams

    override fun onCreate() {
        super.onCreate()
        showOngoingControlNotification(4102, "OmniControl floating control", "AI control bubble is active")
        if (!PermissionStatus.overlayGranted(this)) {
            stopSelf()
            return
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        showBubble()
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun showBubble() {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.TRANSPARENT)
        val circle = TextView(this).apply {
            text = "AI"
            textSize = 15f
            setTextColor(Color.rgb(4, 16, 8))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(40, 232, 121))
                setStroke(2, Color.rgb(160, 255, 195))
            }
            elevation = 12f
        }
        val size = (54 * resources.displayMetrics.density).toInt()
        root.addView(circle, FrameLayout.LayoutParams(size, size))
        bubbleParams = WindowManager.LayoutParams(
            size, size, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (resources.displayMetrics.widthPixels * 0.78f).toInt()
            y = (resources.displayMetrics.heightPixels * 0.35f).toInt()
        }
        root.setOnTouchListener(DragTouchListener { togglePanel() })
        bubble = root
        windowManager.addView(root, bubbleParams)
    }

    private fun togglePanel() {
        panel?.let {
            runCatching { windowManager.removeView(it) }
            panel = null
            return
        }
        val card = TextView(this).apply {
            text = "OMNICONTROL\nجاهز لاستقبال أوامر AI\nلا توجد مهمة نشطة"
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(28, 22, 28, 22)
            background = GradientDrawable().apply {
                setColor(Color.rgb(12, 28, 18))
                cornerRadius = 18f
                setStroke(1, Color.rgb(40, 120, 70))
            }
            elevation = 16f
        }
        val params = WindowManager.LayoutParams(
            (260 * resources.displayMetrics.density).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = bubbleParams.x.coerceAtMost(
                resources.displayMetrics.widthPixels - (280 * resources.displayMetrics.density).toInt()
            ).coerceAtLeast(0)
            y = (bubbleParams.y + 62 * resources.displayMetrics.density).toInt()
        }
        panel = card
        windowManager.addView(card, params)
    }

    override fun onDestroy() {
        panel?.let { runCatching { windowManager.removeView(it) } }
        bubble?.let { runCatching { windowManager.removeView(it) } }
        panel = null
        bubble = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private inner class DragTouchListener(private val onTap: () -> Unit) : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragged = false

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = bubbleParams.x
                    startY = bubbleParams.y
                    dragged = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > 8) dragged = true
                    bubbleParams.x = (startX + dx).coerceIn(0, resources.displayMetrics.widthPixels - view.width)
                    bubbleParams.y = (startY + dy).coerceAtLeast(0)
                    windowManager.updateViewLayout(view, bubbleParams)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) onTap()
                    return true
                }
            }
            return false
        }
    }
}
