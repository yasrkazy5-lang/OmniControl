package com.omnicontrol.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * On-device OCR for screens whose accessibility nodes are missing (games,
 * custom-drawn views, Flutter/Unity surfaces).
 *
 * Uses the bundled ML Kit Latin recognizer. Arabic script is NOT supported by
 * this recognizer; the tool reports that limitation instead of guessing.
 */
object OcrProcessor {
    fun recognise(context: Context, jpeg: ByteArray, timeoutMs: Long = 6000L): JSONObject {
        val bitmap = runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }.getOrNull()
            ?: return JSONObject().put("ok", false).put("error", "Could not decode the screenshot")
        return recogniseBitmap(context, bitmap, timeoutMs).also { bitmap.recycle() }
    }

    fun recogniseBitmap(context: Context, bitmap: Bitmap, timeoutMs: Long = 6000L): JSONObject {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val latch = CountDownLatch(1)
        var output = JSONObject().put("ok", false).put("error", "OCR timed out")
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { text ->
                val blocks = JSONArray()
                var lineCount = 0
                text.textBlocks.forEach { block ->
                    block.lines.forEach { line ->
                        val box = line.boundingBox
                        blocks.put(JSONObject()
                            .put("text", line.text)
                            .put("bounds", JSONObject()
                                .put("left", box?.left ?: 0)
                                .put("top", box?.top ?: 0)
                                .put("right", box?.right ?: 0)
                                .put("bottom", box?.bottom ?: 0)))
                        lineCount++
                    }
                }
                output = JSONObject()
                    .put("ok", true)
                    .put("engine", "mlkit-latin")
                    .put("script", "latin")
                    .put("note", "Arabic script is not supported by this OCR model")
                    .put("lineCount", lineCount)
                    .put("lines", blocks)
                latch.countDown()
            }
            .addOnFailureListener { error ->
                output = JSONObject().put("ok", false).put("error", error.message ?: "OCR failed")
                latch.countDown()
            }
        latch.await(timeoutMs.coerceIn(1000L, 15000L), TimeUnit.MILLISECONDS)
        runCatching { recognizer.close() }
        return output
    }
}
