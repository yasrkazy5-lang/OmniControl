package com.omnicontrol.overlay

import android.annotation.SuppressLint
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.omnicontrol.R
import com.omnicontrol.security.ActionApprovalManager
import com.omnicontrol.security.PermissionStatus
import com.omnicontrol.showOngoingControlNotification

class FloatingControlService : Service() {
    private lateinit var windowManager: WindowManager
    private var bubble: View? = null
    private var panel: View? = null
    private var panelText: TextView? = null
    private var pointer: View? = null
    private var pointerParams: WindowManager.LayoutParams? = null
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private var currentStatus = "جاهز لاستقبال أوامر AI\nلا توجد مهمة نشطة"
    private var currentClientName = "AI"
    private var bubbleLabel: TextView? = null
    private var receiverRegistered = false
    private var approvalPanelActive = false

    private val commandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                OverlayCommandBus.ACTION_STATUS -> {
                    val state = intent.getStringExtra("state") ?: "WORKING"
                    val message = intent.getStringExtra("message") ?: ""
                    currentStatus = "$state\n$message"
                    showStatusPanel()
                }
                OverlayCommandBus.ACTION_POINTER -> {
                    updatePointer(
                        intent.getDoubleExtra("x", 0.5),
                        intent.getDoubleExtra("y", 0.5),
                        intent.getBooleanExtra("pressed", false),
                        intent.getBooleanExtra("visible", true)
                    )
                }
                OverlayCommandBus.ACTION_CLIENT_IDENTITY -> {
                    currentClientName = intent.getStringExtra("clientName")?.take(48)?.ifBlank { "AI" } ?: "AI"
                    bubbleLabel?.text = clientInitials(currentClientName)
                    panelText?.text = getString(R.string.bubble_status_format, currentClientName, currentStatus)
                }
                OverlayCommandBus.ACTION_APPROVAL_REQUEST -> {
                    val id = intent.getStringExtra("approvalId") ?: return
                    val description = intent.getStringExtra("description") ?: "Sensitive action"
                    showApprovalPanel(id, description)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        showOngoingControlNotification(4102, "OmniControl floating control", "AI status bubble and pointer are active")
        if (!PermissionStatus.overlayGranted(this)) {
            stopSelf()
            return
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        currentClientName = getSharedPreferences("mcp_client", Context.MODE_PRIVATE).getString("name", "AI") ?: "AI"
        registerCommandReceiver()
        try {
            showBubble()
            isRunning = true
        } catch (_: Exception) {
            isRunning = false
            stopSelf()
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag") // the flag only exists on API 33+
    private fun registerCommandReceiver() {
        val filter = IntentFilter().apply {
            addAction(OverlayCommandBus.ACTION_STATUS)
            addAction(OverlayCommandBus.ACTION_POINTER)
            addAction(OverlayCommandBus.ACTION_APPROVAL_REQUEST)
            addAction(OverlayCommandBus.ACTION_CLIENT_IDENTITY)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(commandReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(commandReceiver, filter)
        }
        receiverRegistered = true
    }

    // minSdk is 26, so the application-overlay window type is always available.
    private fun overlayType(): Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    private fun showBubble() {
        val root = BubbleRoot(this)
        root.setBackgroundColor(Color.TRANSPARENT)
        val circle = TextView(this).apply {
            text = clientInitials(currentClientName)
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
        val size = dp(54)
        root.addView(circle, FrameLayout.LayoutParams(size, size))
        bubbleLabel = circle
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

    private fun removePanel() {
        approvalPanelActive = false
        panel?.let { runCatching { windowManager.removeView(it) } }
        panel = null
        panelText = null
    }

    private fun togglePanel() {
        if (approvalPanelActive) return
        if (panel != null) removePanel() else showStatusPanel()
    }

    private fun panelParams(): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            dp(280),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = bubbleParams.x.coerceAtMost(resources.displayMetrics.widthPixels - dp(290)).coerceAtLeast(0)
            y = (bubbleParams.y + dp(62)).coerceAtMost(resources.displayMetrics.heightPixels - dp(150))
        }

    private fun showStatusPanel() {
        if (approvalPanelActive) return
        panelText?.let {
            it.text = getString(R.string.bubble_status_format, currentClientName, currentStatus)
            return
        }
        removePanel()
        val card = TextView(this).apply {
            text = getString(R.string.bubble_status_format, currentClientName, currentStatus)
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = panelBackground()
            elevation = 16f
        }
        panel = card
        panelText = card
        windowManager.addView(card, panelParams())
    }

    private fun showApprovalPanel(approvalId: String, description: String) {
        removePanel()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = panelBackground()
            elevation = 20f
        }
        card.addView(TextView(this).apply {
            text = getString(R.string.bubble_approval_title)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(40, 232, 121))
        })
        card.addView(TextView(this).apply {
            text = description
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(0, dp(10), 0, dp(12))
        })
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        buttons.addView(Button(this).apply {
            text = getString(R.string.bubble_deny)
            setOnClickListener {
                val resolved = ActionApprovalManager.resolve(approvalId, false)
                removePanel()
                currentStatus = if (resolved) "DENIED\nAction was not performed" else "EXPIRED\nApproval request is no longer active"
                showStatusPanel()
            }
        })
        buttons.addView(Button(this).apply {
            text = getString(R.string.bubble_approve)
            setTextColor(Color.rgb(4, 16, 8))
            setBackgroundColor(Color.rgb(40, 232, 121))
            setOnClickListener {
                val resolved = ActionApprovalManager.resolve(approvalId, true)
                removePanel()
                currentStatus = if (resolved) "APPROVED\nExecuting requested action" else "EXPIRED\nApproval request is no longer active"
                showStatusPanel()
            }
        })
        card.addView(buttons)
        panel = card
        approvalPanelActive = true
        windowManager.addView(card, panelParams())
    }

    private fun panelBackground() = GradientDrawable().apply {
        setColor(Color.rgb(12, 28, 18))
        cornerRadius = dp(18).toFloat()
        setStroke(dp(1), Color.rgb(40, 120, 70))
    }

    private fun updatePointer(x: Double, y: Double, pressed: Boolean, visible: Boolean) {
        if (!visible) {
            pointer?.let { runCatching { windowManager.removeView(it) } }
            pointer = null
            pointerParams = null
            return
        }
        val size = dp(if (pressed) 34 else 26)
        val view = pointer ?: View(this).also {
            pointer = it
            val params = WindowManager.LayoutParams(
                size, size, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START }
            pointerParams = params
            windowManager.addView(it, params)
        }
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (pressed) Color.argb(105, 40, 232, 121) else Color.argb(35, 40, 232, 121))
            setStroke(dp(2), Color.rgb(40, 232, 121))
        }
        pointerParams?.let { params ->
            params.width = size
            params.height = size
            params.x = (x * resources.displayMetrics.widthPixels).toInt() - size / 2
            params.y = (y * resources.displayMetrics.heightPixels).toInt() - size / 2
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    private fun clientInitials(name: String): String = when {
        name.contains("chatgpt", ignoreCase = true) -> "GPT"
        name.contains("claude", ignoreCase = true) -> "CL"
        name.contains("gemini", ignoreCase = true) -> "GM"
        else -> name.trim().take(2).uppercase().ifBlank { "AI" }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        if (receiverRegistered) runCatching { unregisterReceiver(commandReceiver) }
        removePanel()
        pointer?.let { runCatching { windowManager.removeView(it) } }
        bubble?.let { runCatching { windowManager.removeView(it) } }
        pointer = null
        bubble = null
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile var isRunning: Boolean = false
            private set
    }

    /** The bubble root reports performClick so accessibility services see the tap. */
    private class BubbleRoot(context: Context) : FrameLayout(context) {
        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }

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
                    if (!dragged) {
                        // Report the click to accessibility services, then open the panel.
                        view.performClick()
                        onTap()
                    }
                    return true
                }
            }
            return false
        }
    }
}
