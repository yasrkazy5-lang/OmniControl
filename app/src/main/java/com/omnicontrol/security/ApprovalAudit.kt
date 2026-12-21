package com.omnicontrol.security

import android.content.Context
import com.omnicontrol.diagnostics.ActivityOutcome
import com.omnicontrol.diagnostics.Diagnostics
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One approval record. It answers the owner's question "why was I asked?":
 * the action, its risk, the active mode, the reason and the decision.
 */
data class ApprovalAuditEntry(
    val at: Long,
    val action: String,
    val risk: ActionRisk,
    val mode: ApprovalMode,
    val reason: ApprovalReason,
    val decision: String,
    val source: String
) {
    fun toJson(): JSONObject = JSONObject()
        .put("at", at)
        .put("action", action)
        .put("risk", risk.name)
        .put("mode", mode.name)
        .put("reason", reason.name)
        .put("decision", decision)
        .put("source", source)

    companion object {
        fun fromJson(json: JSONObject): ApprovalAuditEntry = ApprovalAuditEntry(
            at = json.optLong("at", 0L),
            action = json.optString("action"),
            risk = runCatching { ActionRisk.valueOf(json.optString("risk")) }
                .getOrDefault(ActionRisk.ROUTINE),
            mode = ApprovalMode.fromName(json.optString("mode")),
            reason = runCatching { ApprovalReason.valueOf(json.optString("reason")) }
                .getOrDefault(ApprovalReason.NONE),
            decision = json.optString("decision"),
            source = json.optString("source")
        )
    }
}

/**
 * Appends every gate decision to a small local file and to the activity log,
 * so the owner can see why the app asked or stayed silent.
 */
class ApprovalAuditLog(context: Context) {
    private val app = context.applicationContext
    private val file = File(app.filesDir, "approvals/log.json")
    private val lock = Any()

    fun record(entry: ApprovalAuditEntry) {
        runCatching {
            synchronized(lock) {
                val all = readAll()
                all.put(entry.toJson())
                while (all.length() > MAX_ENTRIES) all.remove(0)
                file.parentFile?.mkdirs()
                file.writeText(all.toString())
            }
        }
        runCatching {
            Diagnostics.log(app).record(
                action = "approval · " + entry.action.take(40),
                durationMs = 0,
                target = entry.risk.name.lowercase() + " · " + entry.mode.name.lowercase(),
                outcome = if (entry.decision == "approved" || entry.decision == "auto") {
                    ActivityOutcome.SUCCESS
                } else {
                    ActivityOutcome.CANCELLED
                },
                detail = entry.reason.name.lowercase() + " · " + entry.source
            )
        }
    }

    fun list(limit: Int = 20): List<ApprovalAuditEntry> {
        val all = runCatching { synchronized(lock) { readAll() } }.getOrDefault(JSONArray())
        val entries = ArrayList<ApprovalAuditEntry>(all.length())
        for (index in all.length() - 1 downTo 0) {
            all.optJSONObject(index)?.let { entries.add(ApprovalAuditEntry.fromJson(it)) }
            if (entries.size >= limit) break
        }
        return entries
    }

    fun clear() {
        runCatching { synchronized(lock) { file.parentFile?.mkdirs(); file.writeText("[]") } }
    }

    private fun readAll(): JSONArray =
        runCatching { JSONArray(file.readText()) }.getOrDefault(JSONArray())

    private companion object {
        const val MAX_ENTRIES = 200
    }
}
