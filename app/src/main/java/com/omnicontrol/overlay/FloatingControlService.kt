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
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.omnicontrol.MainActivity
import com.omnicontrol.drawing.DrawingOverlayService
import com.omnicontrol.i18n.LanguageSettings
import com.omnicontrol.i18n.Strings
import com.omnicontrol.mcp.McpServerService
import com.omnicontrol.mcp.RelayState
import com.omnicontrol.security.ActionApprovalManager
import com.omnicontrol.security.ApprovalMode
import com.omnicontrol.security.ApprovalSettings
import com.omnicontrol.security.AutoExecutionState
import com.omnicontrol.security.PermissionStatus
import com.omnicontrol.showOngoingControlNotification

/**
 * The floating control bubble: a small draggable badge that opens a live panel
 * with task progress, errors and in-bubble approval. Nothing is executed before
 * the owner taps ACCEPT.
 */
class FloatingControlService : Service() {
    private lateinit var windowManager: WindowManager
    private var bubble: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panel: View? = null
    private var panelText: TextView? = null
    private var panelState: TextView? = null
    private var panelTitle: TextView? = null
    private var panelMeta: TextView? = null
    private var panelError: TextView? = null
    private var progress: ProgressBarView? = null
    private var approvalBox: LinearLayout? = null
    private var approvalText: TextView? = null
    private var approvalId: String = ""
    private var pointer: View? = null
    private var pointerParams: WindowManager.LayoutParams? = null
    private var bubbleLabel: TextView? = null
    private var statusDot: View? = null

    private var clientName = "AI"
    private var state = "READY"
    private var message = ""
    private var taskTitle = ""
    private var stepIndex = 0
    private var stepTotal = 0
    private var percent = 0
    private var errorText = ""
    private var lastApprovalDescription = ""
    private var receiverRegistered = false

    /** Reads the owner's choice every time, so a language change takes effect. */
    private val strings: Strings
        get() = Strings(LanguageSettings(this).language)

    private val isRtl: Boolean
        get() = LanguageSettings(this).language.isRtl

    private val commandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                OverlayCommandBus.ACTION_STATUS -> {
                    state = intent.getStringExtra("state") ?: "WORKING"
                    message = intent.getStringExtra("message") ?: ""
                    taskTitle = intent.getStringExtra("title") ?: ""
                    stepIndex = intent.getIntExtra("step", 0)
                    stepTotal = intent.getIntExtra("total", 0)
                    percent = intent.getIntExtra("percent", -1)
                    errorText = intent.getStringExtra("error") ?: ""
                    refreshPanel()
                    refreshDot()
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
                    clientName = intent.getStringExtra("clientName")?.take(48)?.ifBlank { "AI" } ?: "AI"
                    bubbleLabel?.text = initials(clientName)
                    refreshPanel()
                }
                OverlayCommandBus.ACTION_APPROVAL_REQUEST -> {
                    val id = intent.getStringExtra("approvalId") ?: return
                    val description = intent.getStringExtra("description") ?: strings.bubbleApprovalTitle
                    showApproval(id, description)
                }
                OverlayCommandBus.ACTION_LANGUAGE -> {
                    showOngoingControlNotification(
                        4102,
                        strings.bubbleNotificationTitle,
                        strings.bubbleNotificationBody
                    )
                    bubble?.contentDescription = strings.bubbleDescription
                    rebuildPanel()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        showOngoingControlNotification(
            4102,
            strings.bubbleNotificationTitle,
            strings.bubbleNotificationBody
        )
        if (!PermissionStatus.overlayGranted(this)) {
            stopSelf()
            return
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        clientName = getSharedPreferences("mcp_client", Context.MODE_PRIVATE).getString("name", "AI") ?: "AI"
        registerCommandReceiver()
        try {
            showBubble()
            isRunning = true
        } catch (_: Exception) {
            isRunning = false
            stopSelf()
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerCommandReceiver() {
        val filter = IntentFilter().apply {
            addAction(OverlayCommandBus.ACTION_STATUS)
            addAction(OverlayCommandBus.ACTION_POINTER)
            addAction(OverlayCommandBus.ACTION_APPROVAL_REQUEST)
                            addAction(OverlayCommandBus.ACTION_CLIENT_IDENTITY)
            addAction(OverlayCommandBus.ACTION_LANGUAGE)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(commandReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(commandReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun overlayType(): Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val root = BubbleRoot(this)
        root.setBackgroundColor(Color.TRANSPARENT)
        val size = dp(56)

        val badge = TextView(this).apply {
            text = initials(clientName)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(4, 21, 11))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(59, 227, 124))
                setStroke(dp(2), Color.rgb(168, 245, 198))
            }
            elevation = 12f
        }
        root.addView(badge, FrameLayout.LayoutParams(size, size))
        bubbleLabel = badge

        val dot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(59, 227, 124))
                setStroke(dp(2), Color.rgb(4, 7, 5))
            }
        }
        root.addView(dot, FrameLayout.LayoutParams(dp(14), dp(14)).apply {
            gravity = Gravity.END or Gravity.BOTTOM
        })
        statusDot = dot

        bubbleParams = WindowManager.LayoutParams(
            size, size, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (resources.displayMetrics.widthPixels * 0.8f).toInt()
            y = (resources.displayMetrics.heightPixels * 0.4f).toInt()
        }
        root.setOnTouchListener(DragTouchListener { togglePanel() })
        root.contentDescription = strings.bubbleDescription
        root.layoutDirection = if (isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        bubble = root
        windowManager.addView(root, bubbleParams)
    }

    private fun refreshDot() {
        val color = when (state.uppercase()) {
            "WORKING", "DONE" -> Color.rgb(59, 227, 124)
            "ERROR" -> Color.rgb(255, 122, 122)
            "WAITING" -> Color.rgb(255, 201, 120)
            else -> Color.rgb(147, 167, 154)
        }
        statusDot?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(dp(2), Color.rgb(4, 7, 5))
        }
    }

    private fun togglePanel() {
        if (approvalId.isNotEmpty()) return
        if (panel != null) removePanel() else showPanel()
    }

    private fun removePanel() {
        panel?.let { runCatching { windowManager.removeView(it) } }
        panel = null
        panelText = null
        panelState = null
        panelTitle = null
        panelMeta = null
        panelError = null
        progress = null
        approvalBox = null
        approvalText = null
    }

    private fun panelParams(): WindowManager.LayoutParams {
        val width = dp(300)
        val maxX = (resources.displayMetrics.widthPixels - width - dp(8)).coerceAtLeast(0)
        val maxY = (resources.displayMetrics.heightPixels - dp(400)).coerceAtLeast(0)
        return WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = bubbleParams?.x?.coerceAtMost(maxX) ?: dp(16)
            y = ((bubbleParams?.y ?: dp(16)) + dp(64)).coerceIn(0, maxY)
        }
    }

    private fun showPanel() {
        removePanel()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = panelBackground()
            elevation = 20f
            layoutParams = panelParams()
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = initials(clientName)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(4, 21, 11))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(59, 227, 124))
            }
        }, LinearLayout.LayoutParams(dp(30), dp(30)))
        header.addView(TextView(this).apply {
            text = clientName
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(237, 245, 239))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(10)
        })
        header.addView(TextView(this).apply {
            text = strings.bubbleClose
            textSize = 9f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(147, 167, 154))
            setPadding(dp(8), dp(8), dp(4), dp(8))
            setOnClickListener { removePanel() }
        })
        card.addView(header)

        val statusLine = TextView(this).apply {
            textSize = 9f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(59, 227, 124))
            setPadding(0, dp(10), 0, 0)
        }
        panelState = statusLine
        card.addView(statusLine)

        panelTitle = TextView(this).apply {
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(237, 245, 239))
        }
        card.addView(panelTitle)

        panelMeta = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.rgb(147, 167, 154))
        }
        card.addView(panelMeta)

        progress = ProgressBarView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(5)
            ).apply { topMargin = dp(8) }
        }
        card.addView(progress)

        panelText = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.rgb(237, 245, 239))
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(panelText)

        panelError = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.rgb(255, 122, 122))
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }
        card.addView(panelError)

        approvalBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, 0)
            visibility = View.GONE
        }
        approvalBox?.addView(TextView(this).apply {
            text = strings.bubbleApprovalTitle
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(255, 201, 120))
        })
        approvalText = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.rgb(237, 245, 239))
            setPadding(0, dp(6), 0, dp(10))
        }
        approvalBox?.addView(approvalText)
        approvalBox?.addView(approvalButtons())
        card.addView(approvalBox)

        card.addView(actionRow())

        card.layoutDirection = if (isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        panel = card
        refreshPanel()
        refreshDot()
        windowManager.addView(card, card.layoutParams)
    }

    private fun approvalButtons(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        row.addView(panelButton(strings.bubbleDeny, danger = true) {
            val id = approvalId
            val resolved = id.isNotEmpty() && ActionApprovalManager.resolve(id, false)
            approvalId = ""
            state = if (resolved) "DENIED" else "EXPIRED"
            message = if (resolved) strings.bubbleDenied else strings.bubbleExpired
            refreshPanel()
            refreshDot()
            if (resolved) removePanel()
        }, LinearLayout.LayoutParams(dp(96), dp(40)).apply { marginEnd = dp(8) })
        row.addView(panelButton(strings.bubbleApprove, danger = false) {
            val id = approvalId
            val resolved = id.isNotEmpty() && ActionApprovalManager.resolve(id, true)
            approvalId = ""
            state = if (resolved) "APPROVED" else "EXPIRED"
            message = if (resolved) strings.bubbleApproved else strings.bubbleExpired
            refreshPanel()
            refreshDot()
            if (resolved) removePanel()
        }, LinearLayout.LayoutParams(dp(120), dp(40)))
        return row
    }

    private fun actionRow(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        top.addView(panelButton(strings.bubbleDraw, danger = false) {
            removePanel()
            runCatching { DrawingOverlayService.start(this@FloatingControlService) }
            state = "DRAWING"
            message = strings.bubbleDrawingHint
            refreshDot()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) })
        top.addView(panelButton(strings.bubbleOpenApp, danger = false) {
            removePanel()
            startActivity(Intent(this@FloatingControlService, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            state = "READY"
            message = strings.bubbleWaiting
            refreshDot()
        }, LinearLayout.LayoutParams(0, dp(40), 1f))
        column.addView(top)
        // The quick stop of no-approval mode: one tap cancels the run and
        // blocks every following step.
        if (ApprovalSettings(this).rules.mode == ApprovalMode.NO_APPROVAL &&
            !AutoExecutionState.stopped
        ) {
            column.addView(panelButton(strings.bubbleStopAuto, danger = true) {
                McpServerService.stopAutomaticExecution()
                removePanel()
                state = "STOPPED"
                message = strings.bubbleAutoStopped
                refreshDot()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply {
                topMargin = dp(8)
            })
        }
        column.addView(panelButton(strings.bubbleStopAll, danger = true) {
            McpServerService.emergencyStop()
            removePanel()
            state = "STOPPED"
            message = strings.bubbleStopped
            refreshDot()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply {
            topMargin = dp(8)
        })
        return column
    }

    private fun panelButton(label: String, danger: Boolean, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 10f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (danger) Color.rgb(255, 122, 122) else Color.rgb(4, 21, 11))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(if (danger) Color.rgb(46, 20, 20) else Color.rgb(59, 227, 124))
                setStroke(dp(1), if (danger) Color.rgb(120, 50, 50) else Color.rgb(168, 245, 198))
            }
            setOnClickListener { onClick() }
        }

    /** Rebuilds the open panel in the current language without losing state. */
    private fun rebuildPanel() {
        val hadPanel = panel != null
        val pendingApproval = approvalId.isNotEmpty()
        val description = lastApprovalDescription
        removePanel()
        if (!hadPanel && !pendingApproval) return
        showPanel()
        if (pendingApproval) showApproval(approvalId, description)
    }

    private fun localizedState(raw: String): String = when (raw.uppercase()) {
        "READY" -> strings.bubbleStateReady
        "WORKING" -> strings.bubbleStateWorking
        "DONE" -> strings.bubbleStateDone
        "ERROR" -> strings.bubbleStateError
        "WAITING" -> strings.bubbleStateWaiting
        "APPROVED" -> strings.bubbleStateApproved
        "DENIED" -> strings.bubbleStateDenied
        "EXPIRED" -> strings.bubbleStateExpired
        "DRAWING" -> strings.bubbleStateDrawing
        "STOPPED" -> strings.bubbleStateStopped
        else -> raw
    }

    private fun refreshPanel() {
        val stateLabel = state.uppercase()
        val color = when (stateLabel) {
            "WORKING", "DONE", "APPROVED" -> Color.rgb(59, 227, 124)
            "ERROR", "DENIED" -> Color.rgb(255, 122, 122)
            "WAITING", "EXPIRED" -> Color.rgb(255, 201, 120)
            else -> Color.rgb(147, 167, 154)
        }
        panelState?.apply {
            text = localizedState(stateLabel)
            setTextColor(color)
        }
        panelTitle?.text = when {
            taskTitle.isNotBlank() -> taskTitle
            stateLabel == "READY" -> strings.bubbleReady
            stateLabel == "DRAWING" -> strings.screenDrawing
            else -> "OmniControl"
        }
        panelMeta?.text = buildString {
            append(if (RelayState.connected) strings.bubbleRelayOnline else strings.bubbleRelayOffline)
            if (stepTotal > 0) {
                append("  ·  ").append(strings.stepOf(stepIndex.coerceAtLeast(1), stepTotal))
                if (percent >= 0) {
                    append("  ·  ")
                    append(percent)
                    append("%")
                }
            }
        }
        panelText?.text = message.ifBlank {
            when (stateLabel) {
                "WORKING" -> strings.bubbleWorking
                "DONE" -> strings.bubbleDone
                "ERROR" -> strings.bubbleError
                else -> strings.bubbleWaiting
            }
        }
        panelError?.visibility = if (errorText.isNotBlank()) View.VISIBLE else View.GONE
        panelError?.text = if (errorText.isNotBlank()) {
            strings.failure(errorText.uppercase().replace(' ', '_'))
        } else ""
        progress?.apply {
            value = when {
                percent >= 0 -> percent / 100f
                stepTotal > 0 -> stepIndex.toFloat() / stepTotal
                else -> 0f
            }
            tint = color
            visibility = if (stepTotal > 0 || percent > 0) View.VISIBLE else View.GONE
            invalidate()
        }
    }

    private fun showApproval(id: String, description: String) {
        approvalId = id
        lastApprovalDescription = description
        val hadPanel = panel != null
        if (!hadPanel) showPanel()
        approvalText?.text = description
        approvalBox?.visibility = View.VISIBLE
        state = "WAITING"
        message = strings.bubbleWaitingApproval
        panel?.let { card ->
            // Show the newest request at once.
            if (card.parent == null) runCatching { windowManager.addView(card, card.layoutParams) }
        }
        refreshPanel()
        refreshDot()
    }

    private fun panelBackground() = GradientDrawable().apply {
        setColor(Color.rgb(10, 16, 12))
        cornerRadius = dp(20).toFloat()
        setStroke(dp(1), Color.rgb(29, 43, 34))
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
            setColor(if (pressed) Color.argb(105, 59, 227, 124) else Color.argb(35, 59, 227, 124))
            setStroke(dp(2), Color.rgb(59, 227, 124))
        }
        pointerParams?.let { params ->
            params.width = size
            params.height = size
            params.x = (x * resources.displayMetrics.widthPixels).toInt() - size / 2
            params.y = (y * resources.displayMetrics.heightPixels).toInt() - size / 2
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    private fun initials(name: String): String = when {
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
        @Volatile
        var isRunning: Boolean = false
            private set
    }

    /** A simple progress bar without an extra dependency. */
    private class ProgressBarView(context: Context) : View(context) {
        var value: Float = 0f
            set(newValue) {
                field = newValue
                invalidate()
            }
        var tint: Int = Color.rgb(59, 227, 124)
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            paint.color = Color.rgb(17, 26, 20)
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), height / 2f, height / 2f, paint)
            paint.color = tint
            canvas.drawRoundRect(0f, 0f, width * value.coerceIn(0f, 1f), height.toFloat(), height / 2f, height / 2f, paint)
        }
    }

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
            val params = bubbleParams ?: return false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragged = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > 8) dragged = true
                    params.x = (startX + dx).coerceIn(0, resources.displayMetrics.widthPixels - view.width)
                    params.y = (startY + dy).coerceAtLeast(0)
                    windowManager.updateViewLayout(view, params)
                    panel?.let { runCatching { windowManager.updateViewLayout(it, panelParams()) } }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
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
