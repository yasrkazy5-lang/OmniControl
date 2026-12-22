package com.omnicontrol.capture

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import com.omnicontrol.showOngoingControlNotification
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * One encoded frame with the real pixel size of the JPEG and its timings.
 * The size comes from the encoder, not from display metrics, so the AI never
 * gets coordinates for an image that does not exist.
 */
data class CapturedFrame(
    val jpeg: ByteArray,
    val width: Int,
    val height: Int,
    val quality: Int,
    val scale: Float,
    val encodeMs: Long = 0L,
    val captureMs: Long = 0L,
    val fresh: Boolean = true,
    val capturedAt: Long = System.currentTimeMillis()
) {
    val base64Bytes: Int get() = ScreenImage.base64Size(jpeg.size)
    val fitsRelay: Boolean get() = ScreenImage.fitsRelay(jpeg.size)
}

/**
 * Real MediaProjection capture, started only after the device owner taps
 * "Start now" in Android's screen-capture dialog.
 *
 * Frames are kept in memory. A screenshot is written to app-private storage on
 * request. Streaming is change-driven: the frame counter only advances when the
 * pixels change, and the capture loop runs at a low, configurable rate.
 *
 * Stability rules:
 * - the foreground notification always uses the mediaProjection type declared
 *   in the manifest (Android 14 throws SecurityException otherwise);
 * - a failure is reported in [ScreenCaptureState.lastError] and stops the
 *   service, but never crashes the app;
 * - resources are released once, and the projection callback cannot re-enter.
 */
// The inlined FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION value is safe here: the
// service declares mediaProjection and the typed startForeground runs on API 29+.
@SuppressLint("InlinedApi")
class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var worker: Handler? = null
    private var displayManager: DisplayManager? = null
    private var lastEncodeAt = 0L

    @Volatile private var frameWidth = 0
    @Volatile private var frameHeight = 0
    @Volatile private var requestedQuality = 80
    @Volatile private var requestedScale = 1f
    @Volatile private var requestedMaxBytes = ScreenImage.RELAY_SAFE_RAW_BYTES
    @Volatile private var released = false
    private val pendingWaiters = mutableListOf<(CapturedFrame?) -> Unit>()

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // The system (or the user) stopped the projection. Clean up without
            // calling projection.stop() again, which would re-enter this callback.
            Log.i(TAG, "MediaProjection stopped by the system")
            release(alsoStopProjection = false)
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        // The service is only started after the owner granted capture, so the
        // mediaProjection type is valid here. If it is not, report and stop.
        try {
            showOngoingControlNotification(
                NOTIFICATION_ID,
                "OmniControl screen capture",
                "Screen frames are available to the connected AI until you stop capture",
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } catch (error: Exception) {
            ScreenCaptureState.lastError =
                "Android refused the capture foreground service: ${error.message ?: "SecurityException"}"
            Log.e(TAG, "Cannot start capture foreground service", error)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                release()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (released) {
                    ScreenCaptureState.lastError = "Capture service was already released"
                    stopSelf()
                    return START_NOT_STICKY
                }
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = intent.getParcelableExtra<Intent>(EXTRA_DATA)
                if (data == null || resultCode != Activity.RESULT_OK) {
                    ScreenCaptureState.lastError = "Screen-capture consent data is missing"
                    Log.w(TAG, "ACTION_START without consent data (resultCode=$resultCode)")
                    stopSelf()
                    return START_NOT_STICKY
                }
                // Android 14 requires the typed foreground service before the
                // projection is created.
                try {
                    showOngoingControlNotification(
                        NOTIFICATION_ID,
                        "OmniControl screen capture",
                        "Screen frames are available to the connected AI until you stop capture",
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    )
                } catch (error: Exception) {
                    ScreenCaptureState.lastError =
                        "Android refused the capture foreground service: ${error.message ?: "SecurityException"}"
                    Log.e(TAG, "Cannot start capture foreground service", error)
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
            else -> {
                // START_STICKY restart with no intent: there is no consent token.
                ScreenCaptureState.lastError = "Capture stopped; grant screen capture again to restart"
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    @Synchronized
    private fun startProjection(resultCode: Int, data: Intent) {
        if (ScreenCaptureState.running || reader != null) {
            ScreenCaptureState.lastError = "Capture already running"
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (manager == null) {
            fail("Android did not provide the MediaProjection service")
            return
        }
        val metrics = screenMetrics()
        frameWidth = metrics.widthPixels
        frameHeight = metrics.heightPixels
        thread = HandlerThread("omnicontrol-capture").also { it.start() }
        worker = Handler(thread!!.looper)
        val active = try {
            manager.getMediaProjection(resultCode, data)
        } catch (error: Exception) {
            fail("MediaProjection refused: ${error.message ?: error.javaClass.simpleName}")
            return
        }
        if (active == null) {
            fail("MediaProjection is null; grant screen capture again")
            return
        }
        projection = active
        try {
            active.registerCallback(projectionCallback, worker)
            val imageReader = ImageReader.newInstance(frameWidth, frameHeight, PixelFormat.RGBA_8888, 2)
            imageReader.setOnImageAvailableListener({ source -> onImageAvailable(source) }, worker)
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
            displayManager = getSystemService(DisplayManager::class.java)
            displayManager?.registerDisplayListener(displayListener, worker)
        } catch (error: Exception) {
            fail("Cannot start the virtual display: ${error.message ?: error.javaClass.simpleName}")
            return
        }
        ScreenCaptureState.running = true
        ScreenCaptureState.lastError = ""
        ScreenCaptureState.width = frameWidth
        ScreenCaptureState.height = frameHeight
        ScreenCaptureState.captureRequest = { quality, scale, timeoutMs, maxBytes ->
            requestFrame(quality, scale, timeoutMs, maxBytes)
        }
        ScreenCaptureState.stopRequest = { stopSelf() }
        Log.i(TAG, "Capture started at ${frameWidth}x$frameHeight")
    }

    /**
     * Rotation and fold changes move the real display size. The virtual display
     * must be recreated, otherwise frames stay old-sized and every coordinate
     * the AI sees is wrong.
     */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != android.view.Display.DEFAULT_DISPLAY) return
            worker?.post { resizeProjection() }
        }
    }

    private fun resizeProjection() {
        val active = projection ?: return
        if (released || !ScreenCaptureState.running) return
        val metrics = screenMetrics()
        if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0) return
        if (metrics.widthPixels == frameWidth && metrics.heightPixels == frameHeight) return
        runCatching {
            displayManager?.unregisterDisplayListener(displayListener)
            runCatching { display?.release() }
            runCatching { reader?.close() }
            val imageReader = ImageReader.newInstance(
                metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 2
            )
            imageReader.setOnImageAvailableListener({ source -> onImageAvailable(source) }, worker)
            reader = imageReader
            display = active.createVirtualDisplay(
                "omnicontrol-screen",
                metrics.widthPixels,
                metrics.heightPixels,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.surface,
                null,
                worker
            )
            displayManager?.registerDisplayListener(displayListener, worker)
            frameWidth = metrics.widthPixels
            frameHeight = metrics.heightPixels
            ScreenCaptureState.width = frameWidth
            ScreenCaptureState.height = frameHeight
            ScreenCaptureState.latestFrame = null
            ScreenCaptureState.latest = null
            Log.i(TAG, "Capture resized to ${frameWidth}x$frameHeight")
        }.onFailure {
            Log.w(TAG, "resize failed: ${it.message}")
            ScreenCaptureState.lastError = "Screen rotated and capture could not resize: ${it.message}"
        }
    }

    private fun fail(message: String) {
        Log.e(TAG, message)
        ScreenCaptureState.lastError = message
        release()
        stopSelf()
    }

    private fun screenMetrics(): DisplayMetrics {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        return metrics
    }

    /**
     * Runs on the capture worker. Frames are only encoded when someone waits for
     * one or when streaming is due, so an idle capture session does not burn CPU.
     */
    private fun onImageAvailable(source: ImageReader) {
        val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return
        try {
            val waiting = synchronized(pendingWaiters) { pendingWaiters.size }
            val streaming = ScreenCaptureState.streamFps > 0.0
            val due = streaming && SystemClock.elapsedRealtime() - lastEncodeAt >= streamIntervalMs()
            if (waiting == 0 && !due) return
            val frame = encode(image, requestedQuality, requestedScale, requestedMaxBytes) ?: return
            lastEncodeAt = SystemClock.elapsedRealtime()
            deliver(frame)
        } catch (error: Exception) {
            Log.w(TAG, "Frame encode failed: ${error.message}")
        } finally {
            runCatching { image.close() }
        }
    }

    private fun streamIntervalMs(): Long {
        val fps = ScreenCaptureState.streamFps.coerceIn(0.2, 2.0)
        return (1000.0 / fps).toLong()
    }

    /**
     * Encodes one frame and shrinks it until it fits the relay message budget.
     * A 1080p screenshot at quality 85 can exceed Cloudflare's 1 MiB WebSocket
     * message limit once base64 is added, so the size is enforced here.
     */
    private fun encode(
        image: android.media.Image,
        quality: Int,
        scale: Float,
        maxBytes: Int
    ): CapturedFrame? = runCatching {
        val startedAt = SystemClock.elapsedRealtime()
        val plane = image.planes[0]
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val width = image.width
        val height = image.height
        val paddedWidth = rowStride / pixelStride
        val bitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(plane.buffer)
        val cropped = if (paddedWidth != width) Bitmap.createBitmap(bitmap, 0, 0, width, height) else bitmap
        val initialScale = scale.coerceIn(0.1f, 1f)
        var scaled = if (initialScale < 0.99f) {
            Bitmap.createScaledBitmap(
                cropped,
                (cropped.width * initialScale).toInt().coerceAtLeast(1),
                (cropped.height * initialScale).toInt().coerceAtLeast(1),
                true
            )
        } else cropped
        var encodeQuality = quality.coerceIn(20, 100)
        val budget = maxBytes.coerceIn(ScreenImage.MIN_RAW_BYTES, ScreenImage.RELAY_SAFE_RAW_BYTES)
        var bytes = ByteArray(0)
        var attempts = 0
        while (true) {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, encodeQuality, out)
            bytes = out.toByteArray()
            if (bytes.size <= budget || attempts >= 4) break
            val next = ScreenImage.nextAttempt(
                ScreenImage.Size(scaled.width, scaled.height), bytes.size, budget, encodeQuality
            )
            if (next == null) {
                encodeQuality = (encodeQuality - 8).coerceAtLeast(40)
                attempts++
                continue
            }
            val smaller = Bitmap.createScaledBitmap(scaled, next.first.width, next.first.height, true)
            if (scaled !== cropped && scaled !== bitmap) scaled.recycle()
            scaled = smaller
            encodeQuality = next.second
            attempts++
        }
        val frameWidth = scaled.width
        val frameHeight = scaled.height
        if (scaled !== bitmap) scaled.recycle()
        if (cropped !== bitmap && cropped !== scaled) cropped.recycle()
        bitmap.recycle()
        if (bytes.isEmpty() || !ScreenImage.fitsRelay(bytes.size)) {
            Log.w(TAG, "encoded frame is too large for the relay: ${bytes.size} bytes")
            return null
        }
        CapturedFrame(
            jpeg = bytes,
            width = frameWidth,
            height = frameHeight,
            quality = encodeQuality,
            scale = initialScale,
            encodeMs = SystemClock.elapsedRealtime() - startedAt
        )
    }.onFailure { Log.w(TAG, "encode: ${it.message}") }.getOrNull()

    private fun deliver(frame: CapturedFrame) {
        val waiters = synchronized(pendingWaiters) {
            val copy = pendingWaiters.toList()
            pendingWaiters.clear()
            copy
        }
        waiters.forEach { waiter -> runCatching { waiter(frame) } }
        ScreenCaptureState.lastError = ""
        val hash = ScreenshotStore.sha256(frame.jpeg)
        ScreenCaptureState.latest = frame.jpeg
        ScreenCaptureState.latestFrame = frame
        ScreenCaptureState.latestAt = System.currentTimeMillis()
        ScreenCaptureState.lastFrameHash = hash
        ScreenCaptureState.lastCaptureMs = frame.encodeMs
        ScreenCaptureState.lastBytes = frame.jpeg.size
        ScreenCaptureState.lastWidth = frame.width
        ScreenCaptureState.lastHeight = frame.height
        ScreenCaptureState.lastQuality = frame.quality
        if (ScreenCaptureState.streamFps > 0.0) {
            if (hash != ScreenCaptureState.streamedHash) {
                ScreenCaptureState.streamedHash = hash
                ScreenCaptureState.seq += 1
            }
        } else {
            ScreenCaptureState.seq += 1
        }
    }

    private fun requestFrame(
        quality: Int,
        scale: Float,
        timeoutMs: Long,
        maxBytes: Int
    ): CapturedFrame? {
        worker ?: return null
        if (!ScreenCaptureState.running) return null
        requestedQuality = quality.coerceIn(20, 100)
        requestedScale = scale.coerceIn(0.1f, 1f)
        requestedMaxBytes = maxBytes.coerceIn(ScreenImage.MIN_RAW_BYTES, ScreenImage.RELAY_SAFE_RAW_BYTES)
        // Fast path: a static screen sends no new frame to MediaProjection, so
        // waiting would burn seconds and return the same pixels. Reuse a young
        // frame immediately instead.
        ScreenCaptureState.latestFrame?.let { cached ->
            val age = System.currentTimeMillis() - cached.capturedAt
            val sameScale = kotlin.math.abs(cached.scale - requestedScale) < 0.01f
            if (age in 0..FAST_REUSE_MS && sameScale) {
                return cached.copy(
                    captureMs = 0L,
                    fresh = age <= FAST_FRESH_MS
                )
            }
        }
        val startedAt = SystemClock.elapsedRealtime()
        val latch = CountDownLatch(1)
        var result: CapturedFrame? = null
        val waiter: (CapturedFrame?) -> Unit = { frame ->
            result = frame?.copy(captureMs = SystemClock.elapsedRealtime() - startedAt)
            latch.countDown()
        }
        synchronized(pendingWaiters) {
            pendingWaiters.add(waiter)
            // Keep at most four requests; stale ones get null so their callers
            // fail fast instead of waiting for the full timeout.
            while (pendingWaiters.size > 4) {
                val stale = pendingWaiters.removeAt(0)
                if (stale !== waiter) stale(null)
            }
        }
        // A caller never waits longer than the short ceiling: on a static
        // screen the last frame is still the current screen.
        val timeout = timeoutMs.coerceIn(400L, FAST_WAIT_MS)
        if (!latch.await(timeout, TimeUnit.MILLISECONDS)) {
            synchronized(pendingWaiters) { pendingWaiters.remove(waiter) }
            // On a static screen MediaProjection sends no new frame. The last
            // frame is still the current screen, so mark it as not fresh and
            // let the client see its age instead of failing silently.
            if (ScreenCaptureState.running) {
                return ScreenCaptureState.latestFrame?.copy(fresh = false)
            }
            return null
        }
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

    @Synchronized
    private fun release(alsoStopProjection: Boolean = true) {
        if (released) return
        released = true
        runCatching { worker?.removeCallbacksAndMessages(null) }
        runCatching { displayManager?.unregisterDisplayListener(displayListener) }
        displayManager = null
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.unregisterCallback(projectionCallback) }
        if (alsoStopProjection) runCatching { projection?.stop() }
        display = null
        reader = null
        projection = null
        ScreenCaptureState.running = false
        ScreenCaptureState.streamFps = 0.0
        ScreenCaptureState.captureRequest = null
        ScreenCaptureState.stopRequest = null
        synchronized(pendingWaiters) {
            pendingWaiters.toList().forEach { waiter -> runCatching { waiter(null) } }
            pendingWaiters.clear()
        }
        thread?.quitSafely()
        thread = null
        worker = null
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        Log.i(TAG, "Capture released")
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "OmniControlCapture"
        private const val NOTIFICATION_ID = 4103
        const val ACTION_START = "com.omnicontrol.capture.START"
        const val ACTION_STOP = "com.omnicontrol.capture.STOP"
        const val ACTION_SET_STREAM = "com.omnicontrol.capture.SET_STREAM"
        const val ACTION_SET_QUALITY = "com.omnicontrol.capture.SET_QUALITY"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "data"
        const val EXTRA_FPS = "fps"
        const val EXTRA_QUALITY = "quality"

        /** Reuse a frame younger than this instead of waiting for a new one. */
        private const val FAST_REUSE_MS = 700L
        /** A reused frame younger than this is reported as fresh. */
        private const val FAST_FRESH_MS = 250L
        /** Hard ceiling for one capture request. */
        private const val FAST_WAIT_MS = 1_800L

        fun startIntent(context: Context, resultCode: Int, data: Intent): Intent =
            Intent(context, ScreenCaptureService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_DATA, data)

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, ScreenCaptureService::class.java)) }
        }

        fun setStream(context: Context, fps: Double, quality: Int) {
            // Never start the service just to change streaming settings; it
            // needs a fresh consent token to run.
            if (!ScreenCaptureState.running) return
            val intent = Intent(context, ScreenCaptureService::class.java)
                .setAction(ACTION_SET_STREAM)
                .putExtra(EXTRA_FPS, fps)
                .putExtra(EXTRA_QUALITY, quality)
            runCatching {
                context.startForegroundService(intent)
            }.onFailure { Log.w(TAG, "setStream failed: ${it.message}") }
        }

        fun capture(
            context: Context? = null,
            quality: Int = 80,
            scale: Float = 1f,
            timeoutMs: Long = 4000L
        ): JSONObject {
            val request = ScreenCaptureState.captureRequest
                ?: return JSONObject().put("ok", false)
                    .put("error", "Screen capture is not running. Ask the phone owner to grant screen capture in OmniControl.")
            val frame = request(quality, scale, timeoutMs, ScreenImage.RELAY_SAFE_RAW_BYTES)
                ?: return JSONObject().put("ok", false)
                    .put("error", "No frame arrived from MediaProjection in time")
            val jpeg = frame.jpeg
            val meta = context?.let {
                ScreenshotStoreHolder.store(it).save(
                    jpeg,
                    frame.width,
                    frame.height,
                    taskId = ScreenCaptureState.taskId,
                    stepId = ScreenCaptureState.stepId
                )
            }
            return JSONObject()
                .put("ok", true)
                .put("mimeType", "image/jpeg")
                .put("bytes", jpeg.size)
                .put("sha256", ScreenshotStore.sha256(jpeg))
                .put("width", frame.width)
                .put("height", frame.height)
                .put("capturedAt", frame.capturedAt)
                .put("captureMs", frame.captureMs)
                .put("encodeMs", frame.encodeMs)
                .put("fresh", frame.fresh)
                .put("streamSeq", ScreenCaptureState.seq)
                .put("savedFile", meta?.optString("file") ?: "")
        }

        fun decodeScreenshot(context: Context, quality: Int, scale: Float): ByteArray? {
            return captureFrame(context, quality, scale)?.jpeg
        }

        /** One frame with real dimensions and timings, or null with a reason in state. */
        fun captureFrame(
            context: Context? = null,
            quality: Int = 80,
            scale: Float = 1f,
            maxBytes: Int = ScreenImage.RELAY_SAFE_RAW_BYTES,
            timeoutMs: Long = 4000L
        ): CapturedFrame? {
            val request = ScreenCaptureState.captureRequest ?: return null
            return request(quality, scale, timeoutMs, maxBytes)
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
    @Volatile var latestFrame: CapturedFrame? = null
    @Volatile var latestAt: Long = 0L
    @Volatile var lastFrameHash: String = ""
    @Volatile var lastCaptureMs: Long = 0L
    @Volatile var lastBytes: Int = 0
    @Volatile var lastWidth: Int = 0
    @Volatile var lastHeight: Int = 0
    @Volatile var lastQuality: Int = 0
    @Volatile var streamedHash: String = ""
    @Volatile var streamFps: Double = 0.0
    @Volatile var streamQuality: Int = 80
    @Volatile var lastError: String = ""
    @Volatile var taskId: String = ""
    @Volatile var stepId: String = ""

    @Volatile var captureRequest: ((Int, Float, Long, Int) -> CapturedFrame?)? = null
    @Volatile var stopRequest: (() -> Unit)? = null

    fun statusJson(): JSONObject = JSONObject()
        .put("running", running)
        .put("width", width)
        .put("height", height)
        .put("frameSeq", seq)
        .put("hasFrame", latest != null)
        .put("latestFrameAt", latestAt)
        .put("lastCaptureMs", lastCaptureMs)
        .put("lastBytes", lastBytes)
        .put("lastImageWidth", lastWidth)
        .put("lastImageHeight", lastHeight)
        .put("lastQuality", lastQuality)
        .put("streaming", streamFps > 0.0)
        .put("streamFps", streamFps)
        .put("streamQuality", streamQuality)
        .put("lastError", lastError)
}

/** Small holder so the capture service can reuse one screenshot store. */
@SuppressLint("StaticFieldLeak") // holds the application context, which lives for the process
object ScreenshotStoreHolder {
    @Volatile private var instance: ScreenshotStore? = null

    fun store(context: Context): ScreenshotStore =
        instance ?: synchronized(this) {
            instance ?: ScreenshotStore(context.applicationContext).also { instance = it }
        }
}
