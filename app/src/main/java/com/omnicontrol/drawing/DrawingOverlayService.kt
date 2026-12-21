package com.omnicontrol.drawing

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.omnicontrol.security.PermissionStatus
import com.omnicontrol.i18n.LanguageSettings
import com.omnicontrol.i18n.Strings
import com.omnicontrol.showOngoingControlNotification
import org.json.JSONArray
import kotlin.math.abs
import kotlin.math.hypot

/**
 * A real overlay canvas above other apps.
 *
 * The owner picks a tool (pen, circle, box, arrow, select), draws, then opens
 * the annotations in the app or lets the AI read them. Drawing never taps the
 * app underneath: the stroke model is separate from the touch controller.
 *
 * The AI can send marks with [start] and they appear as a read-only overlay
 * that closes by itself.
 */
class DrawingOverlayService : Service() {
    private val strings: Strings
        get() = Strings(LanguageSettings(this).language)

    private lateinit var windowManager: WindowManager
    private var root: FrameLayout? = null
    private var canvasView: DrawingView? = null
    private var readOnly = false
    private val strokes = mutableListOf<DrawStroke>()
    private val redoStack = mutableListOf<DrawStroke>()
    private var tool = DrawTool.PEN
    private var strokeColor = DrawStroke.DEFAULT_COLOR
    private var strokeWidth = 0.008f
    private val handler = Handler(Looper.getMainLooper())

    private val autoClose = Runnable { stopSelf() }

    override fun onCreate() {
        super.onCreate()
        showOngoingControlNotification(
            4103,
            strings.drawingNotificationTitle,
            strings.drawingNotificationBody
        )
        if (!PermissionStatus.overlayGranted(this)) {
            stopSelf()
            return
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val marks = intent?.getStringExtra(EXTRA_MARKS)
        if (marks.isNullOrBlank()) {
            readOnly = false
            showCanvas()
        } else {
            readOnly = true
            strokes.clear()
            strokes.addAll(parseMarks(marks))
            showCanvas()
            handler.postDelayed(autoClose, 12_000L)
        }
        return START_NOT_STICKY
    }

    private fun overlayType(): Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    @SuppressLint("ClickableViewAccessibility")
    private fun showCanvas() {
        if (root != null) return
        val container = FrameLayout(this)
        val view = DrawingView()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                (if (readOnly) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0),
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        container.addView(view, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        if (!readOnly) {
            container.addView(buildToolbar(), FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            ))
        }
        root = container
        canvasView = view
        windowManager.addView(container, params)
        isRunning = true
        DrawingRepository.publish(strokes.toList())
    }

    private fun buildToolbar(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (LanguageSettings(this@DrawingOverlayService).language.isRtl)
                View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(12), dp(10), dp(12), dp(18))
            background = GradientDrawable().apply {
                setColor(Color.argb(232, 6, 12, 9))
                setStroke(dp(1), Color.argb(120, 59, 227, 124))
            }
            elevation = 18f
        }
        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val toolButtons = mutableMapOf<DrawTool, TextView>()
        DrawTool.entries.forEach { entry ->
            val button = toolbarButton(strings.drawingTool(entry.label())) {
                tool = entry
                toolButtons.forEach { (key, value) -> styleTool(value, key == tool) }
                canvasView?.activeTool = tool
            }
            toolButtons[entry] = button
            tools.addView(button, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                marginEnd = dp(6)
            })
        }
        styleTool(toolButtons.getValue(tool), true)
        column.addView(tools)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        }
        val colors = listOf(
            DrawStroke.DEFAULT_COLOR,
            Color.WHITE,
            Color.rgb(255, 122, 122),
            Color.rgb(255, 201, 120),
            Color.rgb(124, 199, 255)
        )
        val colorButton = toolbarButton("COLOR") {
            val index = colors.indexOf(strokeColor)
            strokeColor = colors[(index + 1) % colors.size]
            canvasView?.activeColor = strokeColor
            (actions.getChildAt(0) as TextView).setTextColor(strokeColor)
        }
        colorButton.setTextColor(strokeColor)
        actions.addView(colorButton, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        actions.addView(toolbarButton(strings.drawSize) {
            strokeWidth = when {
                abs(strokeWidth - 0.008f) < 0.001f -> 0.014f
                abs(strokeWidth - 0.014f) < 0.001f -> 0.022f
                else -> 0.008f
            }
            canvasView?.activeWidth = strokeWidth
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        actions.addView(toolbarButton(strings.drawUndo) { undo() }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        actions.addView(toolbarButton(strings.drawRedo) { redo() }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        actions.addView(toolbarButton(strings.drawClear) { clear() }, LinearLayout.LayoutParams(0, dp(40), 1f))
        column.addView(actions)
        column.addView(toolbarButton(strings.drawDone) { stopSelf() }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(44)
        ).apply { topMargin = dp(8) })
        return column
    }

    private fun toolbarButton(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(233, 242, 236))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.argb(60, 255, 255, 255))
                setStroke(dp(1), Color.argb(60, 255, 255, 255))
            }
            setOnClickListener { onClick() }
        }

    private fun styleTool(button: TextView, selected: Boolean) {
        button.setTextColor(if (selected) Color.rgb(4, 21, 11) else Color.rgb(233, 242, 236))
        button.background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(if (selected) Color.rgb(59, 227, 124) else Color.argb(60, 255, 255, 255))
            setStroke(dp(1), if (selected) Color.rgb(168, 245, 198) else Color.argb(60, 255, 255, 255))
        }
    }

    private fun addStroke(stroke: DrawStroke) {
        if (stroke.points.isEmpty()) return
        strokes.add(stroke)
        redoStack.clear()
        canvasView?.invalidate()
        DrawingRepository.publish(strokes.toList())
    }

    private fun undo() {
        if (strokes.isNotEmpty()) {
            redoStack.add(strokes.removeAt(strokes.lastIndex))
            canvasView?.invalidate()
            DrawingRepository.publish(strokes.toList())
        }
    }

    private fun redo() {
        if (redoStack.isNotEmpty()) {
            strokes.add(redoStack.removeAt(redoStack.lastIndex))
            canvasView?.invalidate()
            DrawingRepository.publish(strokes.toList())
        }
    }

    private fun clear() {
        strokes.clear()
        redoStack.clear()
        canvasView?.invalidate()
        DrawingRepository.publish(emptyList())
    }

    override fun onDestroy() {
        handler.removeCallbacks(autoClose)
        root?.let { runCatching { windowManager.removeView(it) } }
        root = null
        canvasView = null
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun parseMarks(json: String): List<DrawStroke> = runCatching {
        val array = JSONArray(json)
        val list = ArrayList<DrawStroke>()
        for (index in 0 until array.length()) {
            val objectValue = array.optJSONObject(index) ?: continue
            val candidate = objectValue.optJSONObject("stroke") ?: objectValue
            DrawStroke.fromJson(candidate)?.let(list::add)
        }
        list
    }.getOrDefault(emptyList())

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private inner class DrawingView : View(this@DrawingOverlayService) {
        var activeTool = tool
        var activeColor = strokeColor
        var activeWidth = strokeWidth
        private var livePoints = mutableListOf<DrawPoint>()
        private var drawing = false
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)
            strokes.forEach { drawStroke(canvas, it, w, h) }
            if (livePoints.isNotEmpty()) {
                drawShape(canvas, activeTool, livePoints, activeColor, activeWidth, w, h)
            }
        }

        private fun drawStroke(canvas: Canvas, stroke: DrawStroke, w: Float, h: Float) {
            drawShape(canvas, stroke.tool, stroke.points, stroke.color, stroke.width, w, h)
        }

        @SuppressLint("DrawAllocation") // a path and point list per frame are required by Canvas
        private fun drawShape(
            canvas: Canvas,
            tool: DrawTool,
            source: List<DrawPoint>,
            color: Int,
            widthValue: Float,
            w: Float,
            h: Float
        ) {
            if (source.isEmpty()) return
            paint.color = if (color == 0) activeColor else color
            paint.strokeWidth = dp(2) + widthValue * w
            val points = source.map { PointF(it.x * w, it.y * h) }
            when (tool) {
                DrawTool.PEN -> {
                    val path = Path()
                    path.moveTo(points.first().x, points.first().y)
                    points.drop(1).forEach { path.lineTo(it.x, it.y) }
                    canvas.drawPath(path, paint)
                }
                DrawTool.CIRCLE -> {
                    val box = bounds(source)
                    canvas.drawOval(
                        box.left * w,
                        box.top * h,
                        box.right * w,
                        box.bottom * h,
                        paint
                    )
                }
                DrawTool.RECT -> {
                    val box = bounds(source)
                    canvas.drawRect(
                        box.left * w,
                        box.top * h,
                        box.right * w,
                        box.bottom * h,
                        paint
                    )
                }
                DrawTool.ARROW -> {
                    val start = points.first()
                    val end = points.last()
                    canvas.drawLine(start.x, start.y, end.x, end.y, paint)
                    val angle = kotlin.math.atan2(end.y - start.y, end.x - start.x)
                    val head = dp(16).toFloat() + paint.strokeWidth * 2
                    val left = angle + Math.PI.toFloat() * 0.82f
                    val right = angle - Math.PI.toFloat() * 0.82f
                    canvas.drawLine(end.x, end.y, end.x + head * kotlin.math.cos(left), end.y + head * kotlin.math.sin(left), paint)
                    canvas.drawLine(end.x, end.y, end.x + head * kotlin.math.cos(right), end.y + head * kotlin.math.sin(right), paint)
                }
                DrawTool.SELECT -> {
                    val point = points.last()
                    val radius = dp(20).toFloat()
                    canvas.drawCircle(point.x, point.y, radius, paint)
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(point.x, point.y, dp(3).toFloat(), paint)
                    paint.style = Paint.Style.STROKE
                }
            }
        }

        /** Bounds without allocating a DrawStroke. */
        private fun bounds(points: List<DrawPoint>): StrokeBounds {
            var left = 1f
            var top = 1f
            var right = 0f
            var bottom = 0f
            points.forEach { point ->
                left = minOf(left, point.x)
                top = minOf(top, point.y)
                right = maxOf(right, point.x)
                bottom = maxOf(bottom, point.y)
            }
            return StrokeBounds(left, top, right, bottom)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (readOnly) return false
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)
            val point = DrawPoint(event.x / w, event.y / h).clamped()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    drawing = true
                    livePoints = mutableListOf(point)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!drawing) return false
                    when (activeTool) {
                        DrawTool.PEN -> {
                            val last = livePoints.lastOrNull()
                            if (last == null || hypot(point.x - last.x, point.y - last.y) > 0.002f) {
                                livePoints.add(point)
                                invalidate()
                            }
                        }
                        else -> {
                            livePoints = mutableListOf(livePoints.first(), point)
                            invalidate()
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!drawing) return false
                    drawing = false
                    val final = when (activeTool) {
                        DrawTool.PEN, DrawTool.SELECT -> livePoints.toList()
                        else -> listOf(livePoints.first(), point)
                    }
                    if (final.isNotEmpty()) {
                        addStroke(DrawStroke(activeTool, final, activeColor, activeWidth))
                    }
                    livePoints = mutableListOf()
                    invalidate()
                    return true
                }
            }
            return false
        }
    }

    companion object {
        const val EXTRA_MARKS = "marks"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context, marksJson: String? = null) {
            val intent = Intent(context, DrawingOverlayService::class.java)
            if (!marksJson.isNullOrBlank()) intent.putExtra(EXTRA_MARKS, marksJson)
            context.startForegroundService(intent)
        }
    }
}

private fun DrawTool.label(): String = when (this) {
    DrawTool.PEN -> "PEN"
    DrawTool.CIRCLE -> "CIRCLE"
    DrawTool.RECT -> "BOX"
    DrawTool.ARROW -> "ARROW"
    DrawTool.SELECT -> "SELECT"
}
