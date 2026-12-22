package com.omnicontrol.mcp

import android.app.Service
import android.content.Context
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
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Persistent, user-visible foreground service that:
 *  - registers the device identity/credential with its own Durable Object,
 *  - keeps an authenticated outbound WebSocket to the Cloudflare relay,
 *  - receives authorization requests pushed by the relay (and fetches pending
 *    ones on every connect / app resume / manual refresh),
 *  - shows a high-priority notification and in-app Approve / Deny controls,
 *  - submits the owner's decision with the device credential,
 *  - forwards authorized MCP requests to the local loopback MCP server.
 */
class McpRelayService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val forwardPool = Executors.newCachedThreadPool()
    private val stopped = AtomicBoolean(false)
    private val connecting = AtomicBoolean(false)
    private val pendingMap: MutableMap<String, PendingAuthRequest> = Collections.synchronizedMap(LinkedHashMap())
    private lateinit var client: OkHttpClient
    private lateinit var apiClient: OkHttpClient
    private lateinit var identity: DeviceIdentity
    private lateinit var credentials: McpCredentialStore
    private var socket: WebSocket? = null
    private var retryDelayMs = 2000L

    override fun onCreate() {
        super.onCreate()
        identity = DeviceIdentity(this)
        credentials = McpCredentialStore(this)
        RelayState.deviceId = identity.deviceId
        RelayState.history = RelayStore.loadHistory(this)
        RelayStore.loadPending(this).forEach { pendingMap[it.id] = it }
        // Re-post notifications for requests that were still pending when the
        // process was killed, so the owner never misses an approval prompt.
        publishPending(notifyNew = true)
        RelayNotifications.ensureChannels(this)
        updateOngoingNotification("Connecting securely to the device relay")
        client = OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
        apiClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .build()
        connect()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        updateOngoingNotification(if (isConnected) "Connected to the device relay" else "Connecting securely to the device relay")
        when (intent?.action) {
            ACTION_RECONNECT -> reconnectNow()
            ACTION_REFRESH -> refreshAll()
            ACTION_DECISION -> {
                val requestId = intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty()
                val decision = intent.getStringExtra(EXTRA_DECISION).orEmpty().ifBlank { "deny" }
                if (requestId.isNotBlank()) decide(requestId, decision)
            }
            ACTION_REVOKE -> revoke(intent.getStringExtra(EXTRA_CLIENT_ID).orEmpty())
            else -> {
                // Started by the launcher, boot receiver or sticky restart.
                refreshAll()
            }
        }
        return START_STICKY
    }

    // ---- relay WebSocket -----------------------------------------------------

    private fun connect() {
        if (stopped.get() || !connecting.compareAndSet(false, true)) return
        postState { RelayState.connecting = true }
        val deviceId = identity.deviceId
        val token = credentials.getOrCreateToken()
        val request = Request.Builder()
            .url("$RELAY_BASE_URL/device/$deviceId/connect")
            .header("Authorization", "Bearer $token")
            .build()

        val webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (socket !== webSocket) return
                connecting.set(false)
                retryDelayMs = 2000L
                isConnected = true
                postState {
                    RelayState.connected = true
                    RelayState.connecting = false
                    RelayState.lastError = ""
                    RelayState.lastSyncAt = System.currentTimeMillis()
                }
                updateOngoingNotification("Connected — waiting for AI connection requests")
                refreshAll()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val packet = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (packet.optString("type")) {
                    "request" -> handleMcpForward(webSocket, packet, token)
                    "auth_request" -> packet.optJSONObject("request")?.let { handleAuthRequest(it) }
                    "auth_resolved" -> {
                        val requestId = packet.optString("request_id")
                        if (requestId.isNotBlank()) resolvePending(requestId, packet.optString("status"))
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (socket !== webSocket) return
                connecting.set(false)
                connectionLost("Relay connection closed — retrying")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (socket !== webSocket) return
                connecting.set(false)
                val message = when {
                    response != null && response.code == 401 -> "Device authentication failed (HTTP 401). Reconnect to register this device."
                    response != null && response.code == 403 -> "Device credential rejected (HTTP 403)."
                    response != null -> "Relay refused the connection (HTTP ${response.code})"
                    else -> "Network unavailable — retrying"
                }
                connectionLost(message)
            }
        })
        socket = webSocket
    }

    private fun connectionLost(message: String) {
        if (stopped.get()) return
        isConnected = false
        postState {
            RelayState.connected = false
            RelayState.connecting = true
            RelayState.lastError = message
        }
        updateOngoingNotification("Reconnecting to the device relay…")
        handler.removeCallbacks(reconnectRunnable)
        handler.postDelayed(reconnectRunnable, retryDelayMs)
        retryDelayMs = (retryDelayMs * 2).coerceAtMost(30000L)
    }

    private val reconnectRunnable = Runnable {
        connecting.set(false)
        connect()
    }

    private fun reconnectNow() {
        handler.removeCallbacks(reconnectRunnable)
        retryDelayMs = 2000L
        val old = socket
        socket = null
        runCatching { old?.cancel() }
        connecting.set(false)
        connect()
    }

    // ---- authorization requests ---------------------------------------------

    private fun handleAuthRequest(json: JSONObject) {
        val id = json.optString("id")
        if (id.isBlank()) return
        val request = PendingAuthRequest(
            id = id,
            clientName = json.optString("client_name", "MCP client").ifBlank { "MCP client" },
            scope = json.optString("scope", "mcp"),
            verificationCode = json.optString("verification_code", ""),
            createdAt = json.optLong("created_at", System.currentTimeMillis()),
            expiresAt = json.optLong("expires_at", System.currentTimeMillis() + AUTH_REQUEST_TTL_MS)
        )
        val isNew = !pendingMap.containsKey(id)
        pendingMap[id] = request
        publishPending(notifyNew = false)
        if (isNew) {
            RelayNotifications.showAuthRequest(this, request)
            RelayStore.addHistory(this, "Authorization requested", "${request.clientName} asked to connect")
            postState { RelayState.history = RelayStore.loadHistory(this) }
        }
    }

    private fun resolvePending(requestId: String, status: String) {
        val removed = pendingMap.remove(requestId)
        if (removed != null) {
            RelayNotifications.cancel(this, requestId)
            publishPending(notifyNew = false)
        }
        if (status == "denied" && removed != null) {
            RelayStore.addHistory(this, "Request closed", "${removed.clientName} request is no longer pending")
            postState { RelayState.history = RelayStore.loadHistory(this) }
        }
        executor.execute { refreshClientsInternal() }
    }

    private fun publishPending(notifyNew: Boolean) {
        val list = synchronized(pendingMap) { pendingMap.values.sortedBy { it.createdAt } }
        RelayStore.savePending(this, list)
        postState { RelayState.pending = list }
        if (notifyNew) list.forEach { RelayNotifications.showAuthRequest(this, it) }
    }

    private fun decide(requestId: String, decision: String) {
        postState { RelayState.decidingRequestId = requestId }
        executor.execute {
            runCatching {
                postJson("/device/${identity.deviceId}/approve", JSONObject().put("request_id", requestId).put("decision", decision))
            }.onSuccess { (code, body) ->
                if (code in 200..299) {
                    val entry = pendingMap.remove(requestId)
                    RelayNotifications.cancel(this, requestId)
                    publishPending(notifyNew = false)
                    RelayStore.addHistory(
                        this,
                        if (decision == "approve") "Connection approved" else "Connection denied",
                        entry?.clientName ?: "MCP client"
                    )
                    postState {
                        RelayState.history = RelayStore.loadHistory(this)
                        RelayState.lastError = ""
                        RelayState.lastSyncAt = System.currentTimeMillis()
                    }
                    refreshClientsInternal()
                    refreshDiagnosticsInternal()
                } else {
                    val message = errorMessage(body.optString("error"), code)
                    if (code == 404 || code == 409 || code == 410) {
                        pendingMap.remove(requestId)
                        RelayNotifications.cancel(this, requestId)
                        publishPending(notifyNew = false)
                        RelayStore.addHistory(this, "Request closed", message)
                        postState { RelayState.history = RelayStore.loadHistory(this); RelayState.lastError = message }
                        refreshClientsInternal()
                    } else {
                        postState { RelayState.lastError = message }
                    }
                }
            }.onFailure { error ->
                postState { RelayState.lastError = "Decision failed: ${error.message ?: "network error"}" }
            }
            postState { RelayState.decidingRequestId = "" }
        }
    }

    // ---- device state, clients and revocation --------------------------------

    private fun refreshAll() {
        executor.execute {
            runCatching {
                val (code, _) = postJson("/device/${identity.deviceId}/register", JSONObject())
                if (code in 200..299) postState { RelayState.registered = true }
            }
            refreshPendingInternal()
            refreshClientsInternal()
            refreshDiagnosticsInternal()
        }
    }

    private fun refreshPendingInternal() {
        runCatching { getJson("/device/${identity.deviceId}/pending") }.onSuccess { (code, body) ->
            if (code != 200) {
                if (code == 401 || code == 403) postState { RelayState.lastError = "Device authentication failed. Restart OmniControl to register again." }
                return@onSuccess
            }
            val remote = body.optJSONArray("requests") ?: JSONArray()
            val remoteIds = mutableSetOf<String>()
            for (index in 0 until remote.length()) {
                val item = remote.optJSONObject(index) ?: continue
                val id = item.optString("id")
                if (id.isBlank()) continue
                remoteIds.add(id)
                val request = PendingAuthRequest(
                    id = id,
                    clientName = item.optString("client_name", "MCP client").ifBlank { "MCP client" },
                    scope = item.optString("scope", "mcp"),
                    verificationCode = item.optString("verification_code", ""),
                    createdAt = item.optLong("created_at", System.currentTimeMillis()),
                    expiresAt = item.optLong("expires_at", System.currentTimeMillis() + AUTH_REQUEST_TTL_MS)
                )
                val isNew = !pendingMap.containsKey(id)
                pendingMap[id] = request
                if (isNew) {
                    RelayNotifications.showAuthRequest(this, request)
                    RelayStore.addHistory(this, "Authorization requested", "${request.clientName} asked to connect")
                    postState { RelayState.history = RelayStore.loadHistory(this) }
                }
            }
            val gone = synchronized(pendingMap) { pendingMap.keys.filter { it !in remoteIds } }
            gone.forEach {
                pendingMap.remove(it)
                RelayNotifications.cancel(this, it)
            }
            publishPending(notifyNew = false)
        }.onFailure { error ->
            postState { RelayState.lastError = "Cannot load pending requests: ${error.message ?: "network error"}" }
        }
    }

    private fun refreshClientsInternal() {
        runCatching { getJson("/device/${identity.deviceId}/clients") }.onSuccess { (code, body) ->
            if (code != 200) return@onSuccess
            val array = body.optJSONArray("clients") ?: JSONArray()
            val clients = mutableListOf<ConnectedClient>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val scopes = mutableListOf<String>()
                item.optJSONArray("scopes")?.let { scopeArray ->
                    for (i in 0 until scopeArray.length()) scopeArray.optString(i).takeIf { it.isNotBlank() }?.let { scopes.add(it) }
                }
                clients.add(
                    ConnectedClient(
                        clientId = item.optString("client_id"),
                        name = item.optString("name", "MCP client").ifBlank { "MCP client" },
                        scopes = scopes,
                        accessTokens = item.optInt("access_tokens"),
                        refreshSessions = item.optInt("refresh_sessions"),
                        connectedAt = item.optLong("connected_at"),
                        expiresAt = item.optLong("expires_at")
                    )
                )
            }
            postState { RelayState.clients = clients }
        }
    }

    private fun refreshDiagnosticsInternal() {
        runCatching { getJson("/health", withAuth = false) }.onSuccess { (code, body) ->
            postState {
                RelayState.backendReachable = code == 200
                RelayState.backendVersion = if (code == 200) body.optString("version") else ""
            }
        }.onFailure {
            postState { RelayState.backendReachable = false; RelayState.backendVersion = "" }
        }
        runCatching { getJson("/device/${identity.deviceId}/status") }.onSuccess { (code, body) ->
            if (code == 200) {
                postState {
                    RelayState.registered = body.optBoolean("registered", true)
                    RelayState.lastSyncAt = System.currentTimeMillis()
                }
            } else if (code == 401 || code == 403) {
                postState { RelayState.registered = false }
            }
        }
        // Drop requests that expired locally so the UI does not keep stale prompts.
        val now = System.currentTimeMillis()
        val expired = synchronized(pendingMap) { pendingMap.values.filter { it.expiresAt <= now }.map { it.id } }
        expired.forEach {
            pendingMap.remove(it)
            RelayNotifications.cancel(this, it)
        }
        if (expired.isNotEmpty()) publishPending(notifyNew = false)
    }

    private fun revoke(clientId: String) {
        executor.execute {
            val payload = JSONObject()
            if (clientId.isNotBlank()) payload.put("client_id", clientId)
            runCatching { postJson("/device/${identity.deviceId}/revoke", payload) }.onSuccess { (code, body) ->
                if (code in 200..299) {
                    val revoked = body.optInt("revoked", 0)
                    RelayStore.addHistory(
                        this,
                        if (clientId.isBlank()) "All clients disconnected" else "Client disconnected",
                        "$revoked token(s) revoked"
                    )
                    postState {
                        RelayState.history = RelayStore.loadHistory(this)
                        RelayState.lastError = ""
                        RelayState.lastSyncAt = System.currentTimeMillis()
                    }
                    refreshPendingInternal()
                    refreshClientsInternal()
                    refreshDiagnosticsInternal()
                } else {
                    postState { RelayState.lastError = errorMessage(body.optString("error"), code) }
                }
            }.onFailure { error ->
                postState { RelayState.lastError = "Disconnect failed: ${error.message ?: "network error"}" }
            }
        }
    }

    // ---- local MCP forwarding ------------------------------------------------

    private fun handleMcpForward(webSocket: WebSocket, packet: JSONObject, token: String) {
        val requestId = packet.optString("id")
        val body = packet.optString("body")
        if (requestId.isBlank()) return
        forwardPool.execute {
            val builder = Request.Builder()
                .url(LOCAL_MCP_URL)
                .header("Authorization", "Bearer $token")
            // MCP 2026-07-28 mirrors method and version into HTTP headers and
            // requires the server to validate them against the body. The relay
            // forwards them; keep them so the local server can validate.
            val forwarded = packet.optJSONObject("headers")
            if (forwarded != null) {
                for (name in MCP_FORWARDED_HEADERS) {
                    val value = forwarded.optString(name, "")
                    if (value.isNotBlank() && value.length <= 1024 && value.none { it == '\r' || it == '\n' }) {
                        builder.header(name, value)
                    }
                }
            }
            val request = builder.post(body.toRequestBody(JSON_MEDIA_TYPE)).build()
            val response = runCatching {
                apiClient.newCall(request).execute().use { httpResponse ->
                    JSONObject()
                        .put("type", "response")
                        .put("id", requestId)
                        .put("status", httpResponse.code)
                        .put("body", httpResponse.body?.string() ?: "")
                }
            }.getOrElse { error ->
                val detail = (error.message ?: error.javaClass.simpleName).take(240)
                JSONObject()
                    .put("type", "response")
                    .put("id", requestId)
                    .put("status", 502)
                    .put("body", JSONObject()
                        .put("error", "Local MCP request failed")
                        .put("detail", detail)
                        .put("exception", error.javaClass.simpleName)
                        .toString())
            }
            val text = response.toString()
            // Cloudflare drops a WebSocket message above 1 MiB. Fail with a
            // clear tool error instead of losing the reply silently.
            if (text.toByteArray(Charsets.UTF_8).size > MAX_RELAY_REPLY_BYTES) {
                val fallback = JSONObject()
                    .put("type", "response")
                    .put("id", requestId)
                    .put("status", 502)
                    .put("body", JSONObject()
                        .put("error", "MCP reply exceeded the relay message limit")
                        .put("detail", "Ask for a smaller screenshot: lower maxBytes or scale. No image was delivered.")
                        .toString())
                webSocket.send(fallback.toString())
            } else if (!webSocket.send(text)) {
                postState { RelayState.lastError = "Relay rejected a reply; reconnecting" }
            }
        }
    }

    // ---- HTTP helpers and small utilities --------------------------------------

    private fun getJson(path: String, withAuth: Boolean = true): Pair<Int, JSONObject> {
        val builder = Request.Builder().url(RELAY_BASE_URL + path).get()
        if (withAuth) builder.header("Authorization", "Bearer ${credentials.getOrCreateToken()}")
        apiClient.newCall(builder.build()).execute().use { response ->
            return response.code to parseJson(response.body?.string())
        }
    }

    private fun postJson(path: String, body: JSONObject): Pair<Int, JSONObject> {
        val request = Request.Builder()
            .url(RELAY_BASE_URL + path)
            .header("Authorization", "Bearer ${credentials.getOrCreateToken()}")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        apiClient.newCall(request).execute().use { response ->
            return response.code to parseJson(response.body?.string())
        }
    }

    private fun parseJson(text: String?): JSONObject =
        runCatching { JSONObject(text ?: "") }.getOrElse { JSONObject() }

    private fun errorMessage(error: String, code: Int): String = when (error) {
        "request_expired" -> "This authorization request expired. Start again from your MCP client."
        "already_decided" -> "This request was already decided."
        "request_not_found" -> "This request is no longer pending."
        "unauthorized", "device_credential_mismatch", "device_not_registered" ->
            "Device authentication failed. Reconnect the relay and try again."
        else -> "Server error (HTTP $code)${if (error.isNotBlank()) ": $error" else ""}"
    }

    private fun postState(block: () -> Unit) {
        handler.post(block)
    }

    private fun updateOngoingNotification(text: String) {
        showOngoingControlNotification(4103, "OmniControl remote relay", text)
    }

    override fun onDestroy() {
        stopped.set(true)
        isConnected = false
        postState { RelayState.connected = false; RelayState.connecting = false }
        handler.removeCallbacks(reconnectRunnable)
        runCatching { socket?.close(1000, "OmniControl stopped") }
        socket = null
        executor.shutdownNow()
        forwardPool.shutdownNow()
        if (::client.isInitialized) {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
        if (::apiClient.isInitialized) {
            apiClient.dispatcher.executorService.shutdown()
            apiClient.connectionPool.evictAll()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile var isConnected: Boolean = false
            private set
        const val ACTION_CONNECTION_STATE = "com.omnicontrol.action.RELAY_CONNECTION_STATE"
        const val ACTION_RECONNECT = "com.omnicontrol.action.RECONNECT_RELAY"
        const val ACTION_REFRESH = "com.omnicontrol.action.REFRESH_RELAY"
        const val ACTION_DECISION = "com.omnicontrol.action.RELAY_DECISION"
        const val ACTION_REVOKE = "com.omnicontrol.action.REVOKE_CLIENTS"
        const val EXTRA_REQUEST_ID = "request_id"
        const val EXTRA_DECISION = "decision"
        const val EXTRA_CLIENT_ID = "client_id"
        const val RELAY_BASE_URL = "https://omnicontrol-relay-staging.yasrkazy5.workers.dev"
                private const val MAX_RELAY_REPLY_BYTES = 1_000_000
        private const val LOCAL_MCP_URL ="http://127.0.0.1:8765/mcp"
        private const val AUTH_REQUEST_TTL_MS = 5 * 60 * 1000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val MCP_FORWARDED_HEADERS = listOf(
            "mcp-protocol-version",
            "mcp-method",
            "mcp-name",
            "accept",
            "content-type"
        )

        // Convenience entry points used by the activity and notification actions.
        fun requestRefresh(context: Context) {
            runCatching { context.startForegroundService(Intent(context, McpRelayService::class.java).setAction(ACTION_REFRESH)) }
        }

        fun requestReconnect(context: Context) {
            runCatching { context.startForegroundService(Intent(context, McpRelayService::class.java).setAction(ACTION_RECONNECT)) }
        }

        fun requestDecision(context: Context, requestId: String, decision: String) {
            runCatching {
                context.startForegroundService(
                    Intent(context, McpRelayService::class.java)
                        .setAction(ACTION_DECISION)
                        .putExtra(EXTRA_REQUEST_ID, requestId)
                        .putExtra(EXTRA_DECISION, decision)
                )
            }
        }

        fun requestRevoke(context: Context, clientId: String) {
            runCatching {
                context.startForegroundService(
                    Intent(context, McpRelayService::class.java)
                        .setAction(ACTION_REVOKE)
                        .putExtra(EXTRA_CLIENT_ID, clientId)
                )
            }
        }
    }
}
