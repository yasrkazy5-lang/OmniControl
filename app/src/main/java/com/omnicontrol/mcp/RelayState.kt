package com.omnicontrol.mcp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class PendingAuthRequest(
    val id: String,
    val clientName: String,
    val scope: String,
    val verificationCode: String,
    val createdAt: Long,
    val expiresAt: Long
)

data class ConnectedClient(
    val clientId: String,
    val name: String,
    val scopes: List<String>,
    val accessTokens: Int,
    val refreshSessions: Int,
    val connectedAt: Long,
    val expiresAt: Long
)

data class RelayEvent(
    val timestamp: Long,
    val title: String,
    val detail: String
)

/**
 * Observable state shared between the relay service (which owns the network
 * work) and the Compose dashboard. All fields are updated on the main thread.
 */
object RelayState {
    var connected by mutableStateOf(false)
    var connecting by mutableStateOf(true)
    var registered by mutableStateOf(false)
    var backendReachable by mutableStateOf<Boolean?>(null)
    var backendVersion by mutableStateOf("")
    var deviceId by mutableStateOf("")
    var lastError by mutableStateOf("")
    var lastSyncAt by mutableLongStateOf(0L)
    var decidingRequestId by mutableStateOf("")
    var pending by mutableStateOf<List<PendingAuthRequest>>(emptyList())
    var clients by mutableStateOf<List<ConnectedClient>>(emptyList())
    var history by mutableStateOf<List<RelayEvent>>(emptyList())
}
