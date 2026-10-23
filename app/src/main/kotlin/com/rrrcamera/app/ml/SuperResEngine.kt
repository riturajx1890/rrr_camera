package com.rrrcamera.app.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Log
import com.rrrcamera.app.data.datasource.MlEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val TAG = "SuperResEngine"
private const val MODEL_ASSET = "models/esrgan_lite.tflite"

// Model's own fixed shape — 50x50 in, 200x200 out (a hardcoded 4x scale
// factor, not something the model takes as a parameter).
private const val TILE_INPUT_SIZE = 50
private const val TILE_OUTPUT_SIZE = 200

// The photo is downscaled to a TILE_GRID_COLS x TILE_GRID_ROWS grid of
// TILE_INPUT_SIZE tiles, each tile is super-resolved independently, and the
// TILE_OUTPUT_SIZE results are stitched back into one canvas — see the class
// doc for why a full-sensor-resolution tile grid isn't used.
private const val TILE_GRID_COLS = 8
private const val TILE_GRID_ROWS = 6

/**
 * ESRGAN ("Enhanced Super-Resolution GAN", Wang et al., ECCV 2018 workshops)
 * via LiteRT — replaces a plain digital zoom's naive bicubic upscale with a
 * learned one, for stills captured at a zoom ratio that's pure digital crop
 * (no matching physical lens — see CaptureMode.PHOTO's use of this engine in
 * CapturePhotoUseCase, gated on LensCrossoverDetector's ratios from Step 33).
 *
 * Model provenance: the official TensorFlow team's own ESRGAN-TF2 conversion
 * (captain-pool/tfhub, "esrgan-tf2"), downloaded from the exact URL Google's
 * own `tensorflow/examples` repo (Apache-2.0) uses in its official Android
 * super-resolution sample's download.gradle:
 * https://storage.googleapis.com/download.tensorflow.org/models/tflite/esrgan/ESRGAN.tflite
 * — verified as a real TFLite FlatBuffer (TFL3 magic), ~4.76MB.
 *
 * IMPORTANT — different I/O convention than every other model in this app:
 * this one is NOT normalized to [0,1]. Verified against the TensorFlow team's
 * own inference notebook (tensorflow/examples,
 * lite/examples/super_resolution/ml/super_resolution.ipynb): input is raw
 * RGB pixel values cast straight to float32 (0-255, no division), and output
 * is float32 in roughly the same range, explicitly clipped to [0, 255]
 * before rounding back to pixels (a GAN's output isn't guaranteed to land
 * exactly in range).
 *
 * Real resolution tradeoff, not hidden: this model only ever runs at its own
 * fixed 50x50-in/200x200-out shape, so a full photo can't be super-resolved
 * pixel-for-pixel at native sensor resolution — that would mean tiling a
 * 4000x3000 photo into thousands of 50x50 tiles, each a separate interpreter
 * call, which is not a realistic capture-time cost on a phone (including the
 * "run well on budget devices" ones this app targets). Instead the whole
 * photo is downscaled to a modest TILE_GRID_COLS x TILE_GRID_ROWS proxy
 * (400x300) and tiled at THAT resolution, producing a 1600x1200 final
 * output — a real, explicit resolution cap (not full sensor resolution),
 * genuinely sharper *at that size* than the same photo's naive digital-zoom
 * upscale because it replaces the last upscaling step with a learned one
 * instead of bicubic interpolation. 48 tiles is a deliberately small,
 * bounded number of interpreter calls (unlike per-native-pixel tiling) to
 * keep this a few seconds, not minutes, even on lower-tier hardware.
 */
class SuperResEngine(context: Context, numThreads: Int) {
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

    /** Downscales [photo] to a fixed tile-grid proxy, super-resolves each tile, and stitches the results into a 1600x1200 bitmap. */
    suspend fun upscale(photo: Bitmap): Bitmap = withContext(Dispatchers.Default) {
        val proxyWidth = TILE_GRID_COLS * TILE_INPUT_SIZE
        val proxyHeight = TILE_GRID_ROWS * TILE_INPUT_SIZE
        val proxy = Bitmap.createScaledBitmap(photo, proxyWidth, proxyHeight, true)

        val outputWidth = TILE_GRID_COLS * TILE_OUTPUT_SIZE
        val outputHeight = TILE_GRID_ROWS * TILE_OUTPUT_SIZE
        val output = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)

        val inputBuffer = ByteBuffer
            .allocateDirect(TILE_INPUT_SIZE * TILE_INPUT_SIZE * 3 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
        val outputBuffer = ByteBuffer
            .allocateDirect(TILE_OUTPUT_SIZE * TILE_OUTPUT_SIZE * 3 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())

        try {
            model.lease { interpreter ->
                for (row in 0 until TILE_GRID_ROWS) {
                    for (col in 0 until TILE_GRID_COLS) {
                        // Interpreter.run() can't be interrupted, so cancellation is checked between tiles.
                        ensureActive()
                        val tile = Bitmap.createBitmap(proxy, col * TILE_INPUT_SIZE, row * TILE_INPUT_SIZE, TILE_INPUT_SIZE, TILE_INPUT_SIZE)
                        fillInputBuffer(tile, inputBuffer)
                        tile.recycle()

                        outputBuffer.rewind()
                        interpreter.run(inputBuffer, outputBuffer)
                        outputBuffer.rewind()

                        val tileResult = outputBufferToBitmap(outputBuffer)
                        canvas.drawBitmap(tileResult, (col * TILE_OUTPUT_SIZE).toFloat(), (row * TILE_OUTPUT_SIZE).toFloat(), null)
                        tileResult.recycle()
                    }
                }
            }
        } catch (e: Throwable) {
            output.recycle()
            throw e
        } finally {
            proxy.recycle()
        }
        output
    }

    /** Raw [0,255] pixel values as float32 — this model, unlike every other one in this app, is not [0,1]-normalized. See class doc. */
    private fun fillInputBuffer(tile: Bitmap, buffer: ByteBuffer) {
        buffer.rewind()
        val pixels = IntArray(TILE_INPUT_SIZE * TILE_INPUT_SIZE)
        tile.getPixels(pixels, 0, TILE_INPUT_SIZE, 0, 0, TILE_INPUT_SIZE, TILE_INPUT_SIZE)
        for (pixel in pixels) {
            buffer.putFloat(((pixel ushr 16) and 0xFF).toFloat())
            buffer.putFloat(((pixel ushr 8) and 0xFF).toFloat())
            buffer.putFloat((pixel and 0xFF).toFloat())
        }
        buffer.rewind()
    }

    private fun outputBufferToBitmap(buffer: ByteBuffer): Bitmap {
        val pixels = IntArray(TILE_OUTPUT_SIZE * TILE_OUTPUT_SIZE)
        for (i in pixels.indices) {
            val r = buffer.getFloat(i * 3 * Float.SIZE_BYTES).toClampedByte()
            val g = buffer.getFloat((i * 3 + 1) * Float.SIZE_BYTES).toClampedByte()
            val b = buffer.getFloat((i * 3 + 2) * Float.SIZE_BYTES).toClampedByte()
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bitmap = Bitmap.createBitmap(TILE_OUTPUT_SIZE, TILE_OUTPUT_SIZE, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, TILE_OUTPUT_SIZE, 0, 0, TILE_OUTPUT_SIZE, TILE_OUTPUT_SIZE)
        return bitmap
    }

    /** The model's raw GAN output isn't guaranteed to land in [0,255] — clip, matching the reference notebook's tf.clip_by_value. */
    private fun Float.toClampedByte(): Int = this.roundToInt().coerceIn(0, 255)

    suspend fun close() = model.evict()
}
