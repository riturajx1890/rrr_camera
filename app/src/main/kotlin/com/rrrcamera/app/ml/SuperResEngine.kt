package com.rrrcamera.app.ml

import android.content.Context
import android.graphics.Bitmap
import android.content.pm.ApplicationInfo
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.rrrcamera.app.camera.Lanczos
import java.io.File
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

// Native-resolution path (upscaleNative): each 50-px input tile keeps its
// middle 42 px, so 4 px of context on every side are thrown away (no seams).
private const val SCALE = TILE_OUTPUT_SIZE / TILE_INPUT_SIZE
private const val TILE_BORDER = 4
private const val TILE_STEP = TILE_INPUT_SIZE - 2 * TILE_BORDER
// ~600 model calls is already tens of seconds on a phone CPU; above it the plain photo is kept.
const val MAX_NATIVE_TILES = 600
private const val COMPARE_CROP = 1024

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
 * Resolution (design-review plan Phase 5.3): this used to shrink the whole
 * photo to 400x300 and save the 1600x1200 upscale, so a zoomed photo got
 * invented detail from a tiny copy and lost resolution (off since
 * PLAN_SKIN_AND_ZOOM Z1.1). [upscaleNative] works on the crop's real sensor
 * pixels instead and returns a full-size photo. It costs one model call per
 * 42x42 native pixels, so it stays behind AppContainer's SUPER_RES_ENABLED
 * gate until the debug benchmark against Lanczos-3 says it's worth it.
 */
class SuperResEngine(context: Context, numThreads: Int) {
    private val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val compareDir = File(context.applicationContext.cacheDir, "superres_debug")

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

    /**
     * Super-resolution of the real sensor pixels (design-review plan Phase
     * 5.3; PLAN_SKIN_AND_ZOOM Z1.3). A digitally zoomed photo is a crop the
     * HAL already stretched to full size, so it holds only 1/[digitalZoom]²
     * of its pixel count in real detail. That crop is shrunk back to its
     * native size, ESRGAN upscales it 4× in overlapping 50-px tiles (each
     * tile's border is thrown away, so no seams), and every tile is drawn
     * straight into a [photo]-sized output: no 4× intermediate image is ever
     * held. Returns a new bitmap of [photo]'s size; [photo] is untouched.
     *
     * Cost grows with the native pixel count (one model call per 42×42
     * native pixels), so more than [maxTiles] tiles throws and the caller
     * keeps the plain photo. In debuggable builds the
     * Lanczos upscale of the same native crop and the ESRGAN result are
     * saved side by side (centre crops) with both timings in the log: the
     * benchmark that decides whether this gate is ever turned on.
     */
    suspend fun upscaleNative(photo: Bitmap, digitalZoom: Float, maxTiles: Int = MAX_NATIVE_TILES): Bitmap =
        withContext(Dispatchers.Default) {
            require(digitalZoom > 1f) { "no digital zoom to undo" }
            val outW = photo.width
            val outH = photo.height
            val nativeW = (outW / digitalZoom).roundToInt()
            val nativeH = (outH / digitalZoom).roundToInt()
            require(nativeW >= TILE_INPUT_SIZE && nativeH >= TILE_INPUT_SIZE) { "crop too small: ${nativeW}x$nativeH" }
            val cols = ceilDiv(nativeW, TILE_STEP)
            val rows = ceilDiv(nativeH, TILE_STEP)
            check(cols * rows <= maxTiles) { "${cols * rows} tiles for a ${nativeW}x$nativeH crop, limit $maxTiles" }

            val native = Bitmap.createScaledBitmap(photo, nativeW, nativeH, true)
            val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            val toOut = outW.toFloat() / nativeW
            val toOutY = outH.toFloat() / nativeH
            val inputBuffer = ByteBuffer.allocateDirect(TILE_INPUT_SIZE * TILE_INPUT_SIZE * 3 * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
            val outputBuffer = ByteBuffer.allocateDirect(TILE_OUTPUT_SIZE * TILE_OUTPUT_SIZE * 3 * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
            val tilePixels = IntArray(TILE_INPUT_SIZE * TILE_INPUT_SIZE)
            val start = System.nanoTime()
            try {
                model.lease { interpreter ->
                    for (row in 0 until rows) {
                        for (col in 0 until cols) {
                            ensureActive()
                            // The part of the native crop this tile is responsible for…
                            val keepX0 = col * TILE_STEP
                            val keepY0 = row * TILE_STEP
                            val keepX1 = minOf(nativeW, keepX0 + TILE_STEP)
                            val keepY1 = minOf(nativeH, keepY0 + TILE_STEP)
                            // …read with a border of context, kept inside the crop.
                            val tx = (keepX0 - TILE_BORDER).coerceIn(0, nativeW - TILE_INPUT_SIZE)
                            val ty = (keepY0 - TILE_BORDER).coerceIn(0, nativeH - TILE_INPUT_SIZE)
                            native.getPixels(tilePixels, 0, TILE_INPUT_SIZE, tx, ty, TILE_INPUT_SIZE, TILE_INPUT_SIZE)
                            fillInputBuffer(tilePixels, inputBuffer)
                            outputBuffer.rewind()
                            interpreter.run(inputBuffer, outputBuffer)
                            outputBuffer.rewind()
                            val tile = outputBufferToBitmap(outputBuffer)
                            val src = Rect((keepX0 - tx) * SCALE, (keepY0 - ty) * SCALE, (keepX1 - tx) * SCALE, (keepY1 - ty) * SCALE)
                            val dst = RectF(keepX0 * toOut, keepY0 * toOutY, keepX1 * toOut, keepY1 * toOutY)
                            canvas.drawBitmap(tile, src, dst, paint)
                            tile.recycle()
                        }
                    }
                }
                val esrganMs = (System.nanoTime() - start) / 1_000_000
                Log.i(TAG, "native ESRGAN: ${nativeW}x$nativeH crop, ${cols * rows} tiles, $esrganMs ms")
                if (debuggable) compareWithLanczos(native, output, compareDir, esrganMs)
            } catch (e: Throwable) {
                output.recycle()
                throw e
            } finally {
                native.recycle()
            }
            output
        }

    /** Debug benchmark: the same native crop upscaled by Lanczos-3, both saved as centre crops. */
    private fun compareWithLanczos(native: Bitmap, esrgan: Bitmap, dir: File, esrganMs: Long) {
        val start = System.nanoTime()
        val nativePixels = IntArray(native.width * native.height).also { native.getPixels(it, 0, native.width, 0, 0, native.width, native.height) }
        val lanczos = Lanczos.resize(nativePixels, native.width, native.height, esrgan.width, esrgan.height)
        val lanczosMs = (System.nanoTime() - start) / 1_000_000
        Log.i(TAG, "benchmark: ESRGAN $esrganMs ms vs Lanczos-3 $lanczosMs ms (${esrgan.width}x${esrgan.height})")
        val size = minOf(COMPARE_CROP, esrgan.width, esrgan.height)
        val x0 = (esrgan.width - size) / 2
        val y0 = (esrgan.height - size) / 2
        val stamp = System.currentTimeMillis()
        dir.mkdirs()
        Bitmap.createBitmap(esrgan, x0, y0, size, size).let { crop ->
            File(dir, "${stamp}_esrgan.png").outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
            crop.recycle()
        }
        val lanczosCrop = IntArray(size * size) { i -> lanczos[(y0 + i / size) * esrgan.width + x0 + i % size] }
        Bitmap.createBitmap(lanczosCrop, size, size, Bitmap.Config.ARGB_8888).let { crop ->
            File(dir, "${stamp}_lanczos.png").outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
            crop.recycle()
        }
    }

    private fun ceilDiv(a: Int, b: Int) = (a + b - 1) / b

    /** Raw [0,255] pixel values as float32 — this model, unlike every other one in this app, is not [0,1]-normalized. See class doc. */
    private fun fillInputBuffer(pixels: IntArray, buffer: ByteBuffer) {
        buffer.rewind()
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
