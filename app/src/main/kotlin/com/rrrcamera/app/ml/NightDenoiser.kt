package com.rrrcamera.app.ml

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.rrrcamera.app.data.datasource.MlEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "NightDenoiser"
private const val MODEL_ASSET = "models/night_denoiser.tflite"
private const val MODEL_SIZE = 400

/**
 * MIRNet ("Learning Enriched Features for Real Image Restoration and
 * Enhancement", Zamir et al., CVPR 2020) via LiteRT — a real learned
 * low-light enhancement/denoising model, run on Step 31's classically-
 * merged night frame (not raw single frames — the classical merge already
 * did the heavy lifting; this pass cleans up residual noise/color
 * blotching the merge alone can't fully remove).
 *
 * Provenance/licensing: the weights come from soumik12345/MIRNet (Apache
 * 2.0) — the TF/Keras reimplementation behind the official keras.io MIRNet
 * tutorial — NOT the original paper authors' own repo (swz30/MIRNet),
 * which carries a restrictive "Other"/NOASSERTION license unsuitable for
 * this project. The TFLite conversion (sayakpaul/MIRNet-TFLite-TRT) has no
 * separate LICENSE file of its own, but it's a direct conversion of the
 * Apache-2.0 weights, not a repackaging of the restricted ones. Downloaded
 * from the fixed-shape, metadata-populated, dynamic-range-quantized
 * release on TensorFlow Hub
 * (tfhub.dev/sayakpaul/lite-model/mirnet-fixed/dr/1), verified as a real
 * TFLite FlatBuffer, ~37MB.
 *
 * Fixed 400x400x3 input/output — dynamic-range quantization keeps the
 * interpreter's I/O in plain float32 (only internal weights are
 * quantized), so this needs no quantization scale/zero-point handling,
 * same [0,1] convention as every other model in this app.
 *
 * Real quality tradeoff, not hidden: a full photo is downscaled to 400x400
 * for the model and the *enhanced* 400x400 output is scaled back up — this
 * model wasn't exported for arbitrary resolutions, only this fixed shape.
 * That means the pass can't add per-pixel luminance detail at full
 * resolution; what it can genuinely help with is the plan's actual target
 * symptom, "color blotching in shadows" — chroma noise is typically a
 * lower-spatial-frequency artifact than luminance grain, so a
 * coarser-resolution correction still meaningfully addresses it. A future
 * upgrade path (the "dynamic shape" MIRNet export, or tiling the photo
 * into 400x400 patches) exists if full-resolution correction turns out to
 * matter more in testing.
 */
class NightDenoiser(context: Context, numThreads: Int) {
    // Loaded on first use, one inference at a time — see ModelHost.
    private val model = ModelHost {
        MlEngine.loadInterpreter(context.applicationContext, MODEL_ASSET, numThreads).also {
            Log.d(
                TAG,
                "input=${it.getInputTensor(0).shape().joinToString()} " +
                    "output=${it.getOutputTensor(0).shape().joinToString()}"
            )
        }
    }

    /** Runs [merged] through the model at its native 400x400 resolution, then scales the result back up to [merged]'s own size. */
    suspend fun denoise(merged: Bitmap): Bitmap = withContext(Dispatchers.Default) {
        val resized = Bitmap.createScaledBitmap(merged, MODEL_SIZE, MODEL_SIZE, true)
        val inputBuffer = bitmapToInputBuffer(resized)
        val outputBuffer = ByteBuffer
            .allocateDirect(MODEL_SIZE * MODEL_SIZE * 3 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())

        model.lease { it.run(inputBuffer, outputBuffer) }
        outputBuffer.rewind()

        val denoised = outputBufferToBitmap(outputBuffer)
        Bitmap.createScaledBitmap(denoised, merged.width, merged.height, true)
    }

    private fun bitmapToInputBuffer(bitmap: Bitmap): ByteBuffer {
        val buffer = ByteBuffer
            .allocateDirect(MODEL_SIZE * MODEL_SIZE * 3 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
        val pixels = IntArray(MODEL_SIZE * MODEL_SIZE)
        bitmap.getPixels(pixels, 0, MODEL_SIZE, 0, 0, MODEL_SIZE, MODEL_SIZE)
        for (pixel in pixels) {
            buffer.putFloat(((pixel ushr 16) and 0xFF) / 255f)
            buffer.putFloat(((pixel ushr 8) and 0xFF) / 255f)
            buffer.putFloat((pixel and 0xFF) / 255f)
        }
        buffer.rewind()
        return buffer
    }

    private fun outputBufferToBitmap(buffer: ByteBuffer): Bitmap {
        val pixels = IntArray(MODEL_SIZE * MODEL_SIZE)
        for (i in pixels.indices) {
            val r = (buffer.getFloat(i * 3 * Float.SIZE_BYTES) * 255f).roundToByte()
            val g = (buffer.getFloat((i * 3 + 1) * Float.SIZE_BYTES) * 255f).roundToByte()
            val b = (buffer.getFloat((i * 3 + 2) * Float.SIZE_BYTES) * 255f).roundToByte()
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bitmap = Bitmap.createBitmap(MODEL_SIZE, MODEL_SIZE, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, MODEL_SIZE, 0, 0, MODEL_SIZE, MODEL_SIZE)
        return bitmap
    }

    private fun Float.roundToByte(): Int = this.roundToInt().coerceIn(0, 255)

    suspend fun close() = model.evict()
}
