package com.omnicontrol.mcp

import android.content.Context
import com.omnicontrol.security.DeviceIdentity
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class BearerStatus(
    val hasToken: Boolean,
    val preview: String,
    val createdAt: Long,
    val expiresAt: Long
)

data class IssuedBearer(
    val token: String,
    val preview: String,
    val createdAt: Long,
    val expiresAt: Long
)

/**
 * Talks to the relay's optional bearer-token endpoints. Every call is
 * authenticated with the existing device credential, so only the phone that
 * owns this device can issue, read or revoke the token. The raw token is
 * returned once by [issue] and never placed in a log or an error message.
 */
class BearerTokenApi(context: Context) {
    private val identity = DeviceIdentity(context.applicationContext)
    private val credentials = McpCredentialStore(context.applicationContext)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

    fun status(): Result<BearerStatus> = runCatching {
        val body = call("GET", "/device/${identity.deviceId}/bearer-token", null)
        BearerStatus(
            hasToken = body.optBoolean("has_token", false),
            preview = body.optString("preview", ""),
            createdAt = body.optLong("created_at", 0L),
            expiresAt = body.optLong("expires_at", 0L)
        )
    }

    fun issue(): Result<IssuedBearer> = runCatching {
        val body = call("POST", "/device/${identity.deviceId}/bearer-token", JSONObject())
        val token = body.optString("token", "")
        // Defensive: never accept a malformed value from the network.
        if (!BearerTokenRules.isWellFormed(token)) error("invalid_token")
        IssuedBearer(
            token = token,
            preview = body.optString("preview", BearerTokenRules.preview(token)),
            createdAt = body.optLong("created_at", System.currentTimeMillis()),
            expiresAt = body.optLong("expires_at", 0L)
        )
    }

    fun revoke(): Result<Unit> = runCatching {
        call("POST", "/device/${identity.deviceId}/bearer-token/revoke", JSONObject())
        Unit
    }

    private fun call(method: String, path: String, body: JSONObject?): JSONObject {
        val builder = Request.Builder()
            .url(McpRelayService.RELAY_BASE_URL + path)
            .header("Authorization", "Bearer ${credentials.getOrCreateToken()}")
            .header("Accept", "application/json")
        if (method == "POST") {
            builder.post((body ?: JSONObject()).toString().toRequestBody(JSON_MEDIA_TYPE))
        } else {
            builder.get()
        }
        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            // Error responses name only the HTTP status, never the token value.
            if (!response.isSuccessful) error("relay_http_${response.code}")
            return runCatching { JSONObject(text) }.getOrElse { JSONObject() }
        }
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
