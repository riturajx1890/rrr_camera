package com.rrrcamera.app.ml

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.util.Log
import com.rrrcamera.app.camera.SkinMask
import com.rrrcamera.app.camera.SkinRendering
import com.rrrcamera.app.data.datasource.MlEngine
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "SkinSegmenter"
private const val MODEL_ASSET = "models/selfie_multiclass_256x256.tflite"
private const val INPUT_SIZE = 256

/**
 * Skin, hair and the rest of a person, per pixel (plan PLAN_SKIN_AND_ZOOM
 * S2): MediaPipe "selfie multiclass" segmenter, Apache 2.0, from
 * storage.googleapis.com/mediapipe-models/image_segmenter/selfie_multiclass_256x256
 * (float32, 16.4 MB, sha256 c6748b12…e0e0, TFL3). From its own metadata:
 * input 256×256 RGB normalised with mean 127.5 / std 127.5 (so −1..1, unlike
 * the 0..1 selfie segmenter), output 256×256×6 for background, hair, body
 * skin, face skin, clothes, others.
 *
 * Runs only on shots where the camera saw a face, on a 256×256 copy of the
 * photo; the mask is scaled back up by whoever uses it.
 */
class SkinSegmenter(context: Context, numThreads: Int) {

    private val appContext = context.applicationContext
    private val model = ModelHost { MlEngine.loadInterpreter(appContext, MODEL_ASSET, numThreads) }
    private val debuggable = appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    /** The skin mask and how to render skin in [photo] (S3): face lift for a backlit face, skin colour for the log. */
    suspend fun analyse(photo: Bitmap): SkinRendering = withContext(Dispatchers.Default) {
        val resized = Bitmap.createScaledBitmap(photo, INPUT_SIZE, INPUT_SIZE, true)
        val small = IntArray(INPUT_SIZE * INPUT_SIZE)
        resized.getPixels(small, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        if (resized !== photo) resized.recycle()
        val output = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * SkinMask.CLASSES * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
        model.lease { it.run(toInputBuffer(small), output) }
        output.rewind()
        val values = FloatArray(INPUT_SIZE * INPUT_SIZE * SkinMask.CLASSES)
        output.asFloatBuffer().get(values)
        val mask = SkinMask.fromModelOutput(values, INPUT_SIZE, INPUT_SIZE)
        SkinRendering.plan(mask, small).also { plan ->
            val colour = plan.skinLab?.let { lab ->
                val (hue, chroma) = SkinRendering.hueChroma(lab)
                "L ${lab.first.toInt()} hue ${hue.toInt()}° chroma ${chroma.toInt()}"
            } ?: "n/a"
            Log.i(TAG, "skin ${pct(mask.skinCoverage())}, hair ${pct(mask.hairCoverage())}, face lift ${"%.2f".format(plan.faceLift)}, skin colour $colour")
        }
    }

    /**
     * Debug builds only: [photo] at [INPUT_SIZE] with skin tinted green and
     * hair red, saved to the app's cache as skin_debug/[name].png — how the
     * S2 gate is checked by eye (`adb shell run-as … cat`).
     */
    suspend fun saveDebugOverlay(photo: Bitmap, mask: SkinMask, name: String) = withContext(Dispatchers.IO) {
        if (!debuggable) return@withContext
        val small = Bitmap.createScaledBitmap(photo, mask.width, mask.height, true)
        val pixels = IntArray(mask.width * mask.height)
        small.getPixels(pixels, 0, mask.width, 0, 0, mask.width, mask.height)
        if (small !== photo) small.recycle()
        for (i in pixels.indices) {
            val p = pixels[i]
            var r = (p ushr 16) and 0xFF
            var g = (p ushr 8) and 0xFF
            var b = p and 0xFF
            val s = mask.skin[i]
            val h = mask.hair[i]
            r = (r * (1 - 0.6f * s) + 255 * 0.6f * h).toInt().coerceIn(0, 255)
            g = (g * (1 - 0.6f * h) + 255 * 0.6f * s).toInt().coerceIn(0, 255)
            b = (b * (1 - 0.6f * (s + h).coerceAtMost(1f))).toInt().coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val overlay = Bitmap.createBitmap(pixels, mask.width, mask.height, Bitmap.Config.ARGB_8888)
        val dir = File(appContext.cacheDir, "skin_debug").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { overlay.compress(Bitmap.CompressFormat.PNG, 100, it) }
        overlay.recycle()
    }

    private fun toInputBuffer(pixels: IntArray): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 3 * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
        for (p in pixels) {
            buffer.putFloat((((p ushr 16) and 0xFF) - 127.5f) / 127.5f)
            buffer.putFloat((((p ushr 8) and 0xFF) - 127.5f) / 127.5f)
            buffer.putFloat(((p and 0xFF) - 127.5f) / 127.5f)
        }
        buffer.rewind()
        return buffer
    }

    private fun pct(f: Float) = "${(f * 100).toInt()}%"

    suspend fun close() = model.evict()
}
