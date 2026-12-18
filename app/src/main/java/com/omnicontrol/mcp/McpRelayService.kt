package com.omnicontrol.mcp

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.omnicontrol.security.DeviceIdentity
import com.omnicontrol.showOngoingControlNotification
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class McpRelayService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newCachedThreadPool()
    private val stopped = AtomicBoolean(false)
    private val connecting = AtomicBoolean(false)
    private lateinit var client: OkHttpClient
    private var socket: WebSocket? = null
    private var retryDelayMs = 3000L

    override fun onCreate() {
        super.onCreate()
        showOngoingControlNotification(4103, "OmniControl remote relay", "Connecting securely to the device relay")
        client = OkHttpClient.Builder()
            .pingInterval(25, TimeUnit.SECONDS)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        connect()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_RECONNECT) {
            socket?.close(1000, "MCP link key rotated")
            handler.removeCallbacks(reconnectRunnable)
            handler.postDelayed(reconnectRunnable, 500)
        } else {
            connect()
        }
        return START_STICKY
    }

    private fun connect() {
        if (stopped.get() || !connecting.compareAndSet(false, true)) return
        val deviceId = DeviceIdentity(this).deviceId
        val token = McpCredentialStore(this).getOrCreateToken()
        val request = Request.Builder()
            .url("$RELAY_BASE_URL/device/$deviceId/connect")
            .header("Authorization", "Bearer $token")
            .header("X-OmniControl-Link-Key", McpCredentialStore(this).getOrCreatePublicLinkKey())
            .build()

        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                connecting.set(false)
                retryDelayMs = 3000L
                isConnected = true
                publishConnectionState(true)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val packet = runCatching { JSONObject(text) }.getOrNull() ?: return
                if (packet.optString("type") != "request") return
                val requestId = packet.optString("id")
                val body = packet.optString("body")
                if (requestId.isBlank()) return
                executor.execute { forwardRequest(webSocket, requestId, body, token) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isConnected = false
                publishConnectionState(false)
                connecting.set(false)
                scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isConnected = false
                publishConnectionState(false)
                connecting.set(false)
                scheduleReconnect()
            }
        })
    }

    private fun forwardRequest(webSocket: WebSocket, requestId: String, body: String, token: String) {
        val request = Request.Builder()
            .url(LOCAL_MCP_URL)
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val packet = runCatching {
            client.newCall(request).execute().use { response ->
                JSONObject()
                    .put("type", "response")
                    .put("id", requestId)
                    .put("status", response.code)
                    .put("body", response.body?.string() ?: "")
            }
        }.getOrElse {
            JSONObject()
                .put("type", "response")
                .put("id", requestId)
                .put("status", 502)
                .put("body", JSONObject().put("error", "Local MCP request failed").toString())
        }
        webSocket.send(packet.toString())
    }

    private fun publishConnectionState(connected: Boolean) {
        sendBroadcast(
            Intent(ACTION_CONNECTION_STATE)
                .setPackage(packageName)
                .putExtra("connected", connected)
        )
    }

    private fun scheduleReconnect() {
        if (stopped.get()) return
        handler.removeCallbacks(reconnectRunnable)
        handler.postDelayed(reconnectRunnable, retryDelayMs)
        retryDelayMs = (retryDelayMs * 2).coerceAtMost(30000L)
    }

    private val reconnectRunnable = Runnable { connect() }

    override fun onDestroy() {
        stopped.set(true)
        isConnected = false
        publishConnectionState(false)
        handler.removeCallbacks(reconnectRunnable)
        socket?.close(1000, "OmniControl stopped")
        socket = null
        executor.shutdownNow()
        if (::client.isInitialized) {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile var isConnected: Boolean = false
            private set
        const val ACTION_CONNECTION_STATE = "com.omnicontrol.action.RELAY_CONNECTION_STATE"
        const val ACTION_RECONNECT = "com.omnicontrol.action.RECONNECT_RELAY"
        const val RELAY_BASE_URL = "https://omnicontrol-relay-staging.yasrkazy5.workers.dev"
        private const val LOCAL_MCP_URL = "http://127.0.0.1:8765/mcp"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
