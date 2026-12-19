package com.omnicontrol.capture

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves screenshots and their metadata inside app-private storage.
 *
 * Each JPEG gets a JSON sidecar with the time, size, pixel dimensions, SHA-256,
 * and — when a task is running — the task id and step id, so a shot can be
 * matched to the step that produced it. Old files are pruned automatically.
 */
class ScreenshotStore(private val context: Context) {
    private val directory: File
        get() = File(context.filesDir, "screenshots").apply { mkdirs() }

    fun save(
        jpeg: ByteArray,
        width: Int,
        height: Int,
        taskId: String = "",
        stepId: String = "",
        note: String = ""
    ): JSONObject? {
        if (jpeg.isEmpty()) return null
        val stamp = System.currentTimeMillis()
        val name = "shot-" + SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date(stamp))
        return runCatching {
            val image = File(directory, "$name.jpg")
            image.writeBytes(jpeg)
            val meta = JSONObject()
                .put("file", image.name)
                .put("capturedAt", stamp)
                .put("bytes", jpeg.size)
                .put("width", width)
                .put("height", height)
                .put("sha256", sha256(jpeg))
                .put("taskId", taskId)
                .put("stepId", stepId)
                .put("note", note.take(200))
            File(directory, "$name.json").writeText(meta.toString())
            prune()
            meta
        }.getOrNull()
    }

    fun read(fileName: String): ByteArray? {
        if (fileName.contains('/') || fileName.contains("..")) return null
        return runCatching { File(directory, fileName).readBytes() }.getOrNull()
    }

    fun list(limit: Int = 20): List<JSONObject> {
        val files = directory.listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() }
            ?: return emptyList()
        return files.take(limit.coerceIn(1, 100)).mapNotNull { file ->
            runCatching { JSONObject(file.readText()) }.getOrNull()
        }
    }

    private fun prune() {
        val files = directory.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_FILES).forEach { runCatching { it.delete() } }
    }

    companion object {
        private const val MAX_FILES = 80

        fun sha256(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
