package com.omnicontrol.capture

import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import com.omnicontrol.showOngoingControlNotification
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Real MediaProjection capture, started only after the device owner taps
 * "Start now" in Android's screen-capture dialog.
 *
 * Frames are kept in memory. A screenshot is written to app-private storage on
 * request. Streaming is change-driven: the frame counter only advances when the
 * pixels change, and the capture loop runs at a low, configurable rate.
 */
class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var worker: Handler? = null

    @Volatile private var frameWidth = 0
    @Volatile private var frameHeight = 0
    @Volatile private var requestedQuality = 80
    @Volatile private var requestedScale = 1f
    @Volatile private var pendingWaiters = mutableListOf<(ByteArray?) -> Unit>()

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            release()
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        showOngoingControlNotification(
            NOTIFICATION_ID,
            "OmniControl screen capture",
            "Screen frames are available to the connected AI until you stop capture"
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                release()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = intent.getParcelableExtra<Intent>(EXTRA_DATA)
                if (data == null) {
                    ScreenCaptureState.lastError = "Screen-capture consent data is missing"
                    stopSelf()
                    return START_NOT_STICKY
                }
                startProjection(resultCode, data)
            }
            ACTION_SET_STREAM -> {
                ScreenCaptureState.streamFps = intent.getDoubleExtra(EXTRA_FPS, 0.0)
                ScreenCaptureState.streamQuality = intent.getIntExtra(EXTRA_QUALITY, 80)
                if (ScreenCaptureState.streamFps > 0.0) scheduleStream() else stopStreamLoop()
            }
            ACTION_SET_QUALITY -> {
                ScreenCaptureState.streamQuality = intent.getIntExtra(EXTRA_QUALITY, 80)
            }
        }
        return START_STICKY
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        if (ScreenCaptureState.running) {
            ScreenCaptureState.lastError = "Capture already running"
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val metrics = screenMetrics()
        frameWidth = metrics.widthPixels
        frameHeight = metrics.heightPixels
        thread = HandlerThread("omnicontrol-capture").also { it.start() }
        worker = Handler(thread!!.looper)
        try {
            projection = manager.getMediaProjection(resultCode, data)
        } catch (error: Exception) {
            ScreenCaptureState.lastError = "MediaProjection refused: ${error.message}"
            release()
            stopSelf()
            return
        }
        val active = projection ?: run {
            ScreenCaptureState.lastError = "MediaProjection is null"
            release()
            stopSelf()
            return
        }
        active.registerCallback(projectionCallback, worker)
        val imageReader = ImageReader.newInstance(frameWidth, frameHeight, PixelFormat.RGBA_8888, 2)
        imageReader.setOnImageAvailableListener({ source ->
            val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                val jpeg = encode(image)
                if (jpeg != null) deliver(jpeg)
            } finally {
                runCatching { image.close() }
            }
        }, worker)
        reader = imageReader
        display = active.createVirtualDisplay(
            "omnicontrol-screen",
            frameWidth,
            frameHeight,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.surface,
            null,
            worker
        )
        ScreenCaptureState.running = true
        ScreenCaptureState.lastError = ""
        ScreenCaptureState.width = frameWidth
        ScreenCaptureState.height = frameHeight
        ScreenCaptureState.captureRequest = { quality, scale, timeoutMs ->
            requestFrame(quality, scale, timeoutMs)
        }
        ScreenCaptureState.stopRequest = { stopSelf() }
    }

    private fun screenMetrics(): DisplayMetrics {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        return metrics
    }

    private fun encode(image: android.media.Image): ByteArray? = runCatching {
        val plane = image.planes[0]
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val width = image.width
        val height = image.height
        val paddedWidth = rowStride / pixelStride
        val bitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(plane.buffer)
        val cropped = if (paddedWidth != width) Bitmap.createBitmap(bitmap, 0, 0, width, height) else bitmap
        val scale = requestedScale.coerceIn(0.1f, 1f)
        val scaled = if (scale < 0.99f) {
            Bitmap.createScaledBitmap(
                cropped,
                (cropped.width * scale).toInt().coerceAtLeast(1),
                (cropped.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else cropped
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, requestedQuality.coerceIn(20, 100), out)
        if (scaled !== bitmap) scaled.recycle()
        if (cropped !== bitmap && cropped !== scaled) cropped.recycle()
        bitmap.recycle()
        val bytes = out.toByteArray()
        if (bytes.isEmpty()) null else bytes
    }.getOrNull()

    private fun deliver(jpeg: ByteArray) {
        val waiters = synchronized(pendingWaiters) {
            val copy = pendingWaiters.toList()
            pendingWaiters.clear()
            copy
        }
        waiters.forEach { it(jpeg) }
        ScreenCaptureState.lastError = ""
        if (ScreenCaptureState.streamFps > 0.0) {
            val hash = ScreenshotStore.sha256(jpeg)
            ScreenCaptureState.latest = jpeg
            ScreenCaptureState.latestAt = System.currentTimeMillis()
            ScreenCaptureState.lastFrameHash = hash
            if (hash != ScreenCaptureState.streamedHash) {
                ScreenCaptureState.streamedHash = hash
                ScreenCaptureState.seq += 1
            }
        } else {
            ScreenCaptureState.latest = jpeg
            ScreenCaptureState.latestAt = System.currentTimeMillis()
            ScreenCaptureState.lastFrameHash = ScreenshotStore.sha256(jpeg)
            ScreenCaptureState.seq += 1
        }
    }

    private fun requestFrame(quality: Int, scale: Float, timeoutMs: Long): ByteArray? {
        val handler = worker ?: return null
        requestedQuality = quality.coerceIn(20, 100)
        requestedScale = scale.coerceIn(0.1f, 1f)
        val latch = CountDownLatch(1)
        var result: ByteArray? = null
        handler.post {
            synchronized(pendingWaiters) {
                pendingWaiters.add { bytes ->
                    result = bytes
                    latch.countDown()
                }
            }
            if (pendingWaiters.size > 4) {
                // Drop stale requests; the newest frame wins.
                synchronized(pendingWaiters) {
                    if (pendingWaiters.size > 4) {
                        pendingWaiters.dropLast(1).forEach { it(null) }
                        pendingWaiters.retainAll { it === pendingWaiters.last() }
                    }
                }
            }
        }
        if (!latch.await(timeoutMs.coerceIn(500L, 8000L), TimeUnit.MILLISECONDS)) return null
        return result
    }

    // ---------------------------------------------------------------- streaming

    private val streamRunnable = object : Runnable {
        override fun run() {
            val fps = ScreenCaptureState.streamFps
            if (fps <= 0.0 || !ScreenCaptureState.running) return
            worker?.post {
                requestedQuality = ScreenCaptureState.streamQuality
                requestedScale = 0.6f
            }
            val delay = (1000.0 / fps.coerceIn(0.2, 2.0)).toLong()
            worker?.postDelayed(this, delay)
        }
    }

    private fun scheduleStream() {
        worker?.removeCallbacks(streamRunnable)
        worker?.post(streamRunnable)
    }

    private fun stopStreamLoop() {
        worker?.removeCallbacks(streamRunnable)
    }

    private fun release() {
        runCatching { worker?.removeCallbacksAndMessages(null) }
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.unregisterCallback(projectionCallback) }
        runCatching { projection?.stop() }
        display = null
        reader = null
        projection = null
        ScreenCaptureState.running = false
        ScreenCaptureState.streamFps = 0.0
        ScreenCaptureState.captureRequest = null
        ScreenCaptureState.stopRequest = null
        thread?.quitSafely()
        thread = null
        worker = null
        synchronized(pendingWaiters) {
            pendingWaiters.forEach { it(null) }
            pendingWaiters.clear()
        }
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val NOTIFICATION_ID = 4103
        const val ACTION_START = "com.omnicontrol.capture.START"
        const val ACTION_STOP = "com.omnicontrol.capture.STOP"
        const val ACTION_SET_STREAM = "com.omnicontrol.capture.SET_STREAM"
        const val ACTION_SET_QUALITY = "com.omnicontrol.capture.SET_QUALITY"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "data"
        const val EXTRA_FPS = "fps"
        const val EXTRA_QUALITY = "quality"

        fun startIntent(context: Context, resultCode: Int, data: Intent): Intent =
            Intent(context, ScreenCaptureService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_DATA, data)

        fun stop(context: Context) {
            runCatching {
                context.startService(Intent(context, ScreenCaptureService::class.java).setAction(ACTION_STOP))
            }
        }

        fun setStream(context: Context, fps: Double, quality: Int) {
            runCatching {
                context.startService(
                    Intent(context, ScreenCaptureService::class.java)
                        .setAction(ACTION_SET_STREAM)
                        .putExtra(EXTRA_FPS, fps)
                        .putExtra(EXTRA_QUALITY, quality)
                )
            }
        }

        fun capture(
            context: Context? = null,
            quality: Int = 80,
            scale: Float = 1f,
            timeoutMs: Long = 4000L
        ): JSONObject {
            val request = ScreenCaptureState.captureRequest
                ?: return JSONObject().put("ok", false).put("error", "Screen capture is not running. Ask the phone owner to grant screen capture in OmniControl.")
            val jpeg = request(quality, scale, timeoutMs)
                ?: return JSONObject().put("ok", false).put("error", "No frame arrived from MediaProjection in time")
            val meta = context?.let {
                ScreenshotStoreHolder.store(it).save(
                    jpeg,
                    ScreenCaptureState.width,
                    ScreenCaptureState.height,
                    taskId = ScreenCaptureState.taskId,
                    stepId = ScreenCaptureState.stepId
                )
            }
            return JSONObject()
                .put("ok", true)
                .put("mimeType", "image/jpeg")
                .put("bytes", jpeg.size)
                .put("sha256", ScreenshotStore.sha256(jpeg))
                .put("width", ScreenCaptureState.width)
                .put("height", ScreenCaptureState.height)
                .put("capturedAt", System.currentTimeMillis())
                .put("streamSeq", ScreenCaptureState.seq)
                .put("savedFile", meta?.optString("file") ?: "")
        }

        fun decodeScreenshot(context: Context, quality: Int, scale: Float): ByteArray? {
            val request = ScreenCaptureState.captureRequest ?: return null
            return request(quality, scale, 4000L)
        }
    }
}

/**
 * Process-wide capture state. The MCP server (loopback HTTP thread) reads this,
 * the accessibility-free capture service writes it.
 */
object ScreenCaptureState {
    @Volatile var running: Boolean = false
    @Volatile var width: Int = 0
    @Volatile var height: Int = 0
    @Volatile var seq: Int = 0
    @Volatile var latest: ByteArray? = null
    @Volatile var latestAt: Long = 0L
    @Volatile var lastFrameHash: String = ""
    @Volatile var streamedHash: String = ""
    @Volatile var streamFps: Double = 0.0
    @Volatile var streamQuality: Int = 80
    @Volatile var lastError: String = ""
    @Volatile var taskId: String = ""
    @Volatile var stepId: String = ""

    var captureRequest: ((Int, Float, Long) -> ByteArray?)? = null
    var stopRequest: (() -> Unit)? = null

    fun statusJson(): JSONObject = JSONObject()
        .put("running", running)
        .put("width", width)
        .put("height", height)
        .put("frameSeq", seq)
        .put("hasFrame", latest != null)
        .put("latestFrameAt", latestAt)
        .put("streaming", streamFps > 0.0)
        .put("streamFps", streamFps)
        .put("streamQuality", streamQuality)
        .put("lastError", lastError)
}

/** Small holder so the capture service can reuse one screenshot store. */
object ScreenshotStoreHolder {
    @Volatile private var instance: ScreenshotStore? = null

    fun store(context: Context): ScreenshotStore =
        instance ?: synchronized(this) {
            instance ?: ScreenshotStore(context.applicationContext).also { instance = it }
        }
}
