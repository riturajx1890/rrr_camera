package com.rrrcamera.app.ml

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.rrrcamera.app.data.datasource.MlEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "SegmentationEngine"
private const val MODEL_ASSET = "models/selfie_segmenter.tflite"

// MediaPipe Selfie Segmentation, general variant (Apache 2.0). Input
// 256x256x3, output 256x256x1 — verified against the model's own docs
// (https://ai.google.dev/edge/mediapipe/solutions/vision/image_segmenter),
// not guessed. Model file itself downloaded and verified (real TFLite
// FlatBuffer signature, ~244KB) from
// storage.googleapis.com/mediapipe-models/image_segmenter/selfie_segmenter.
private const val INPUT_SIZE = 256

/**
 * Person/background segmentation via LiteRT. Mask values are the model's
 * own output at its native 256x256 resolution — [0,1] confidence that a
 * pixel belongs to a person, not yet resized to match a full-resolution
 * photo. Resizing/compositing against a real capture is DepthEstimator's
 * and CapturePortraitUseCase's job (Step 27), not this engine's.
 */
class SegmentationEngine(context: Context, numThreads: Int) {
    // Shared by Portrait and scene detection, which can overlap (scene
    // detection runs in the background after every shot) — ModelHost
    // serialises them, since an Interpreter isn't safe for concurrent run().
    private val model = ModelHost { MlEngine.loadInterpreter(context.applicationContext, MODEL_ASSET, numThreads) }

    /** Returns a 256x256 FloatArray, row-major, one person-confidence value (0..1) per pixel. */
    suspend fun segment(input: Bitmap): FloatArray = withContext(Dispatchers.Default) {
        val resized = Bitmap.createScaledBitmap(input, INPUT_SIZE, INPUT_SIZE, true)
        val inputBuffer = bitmapToInputBuffer(resized)
        val outputBuffer = ByteBuffer
            .allocateDirect(INPUT_SIZE * INPUT_SIZE * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())

        model.lease { it.run(inputBuffer, outputBuffer) }

        outputBuffer.rewind()
        val mask = FloatArray(INPUT_SIZE * INPUT_SIZE)
        var sum = 0f
        for (i in mask.indices) {
            val v = outputBuffer.getFloat(i * Float.SIZE_BYTES)
            mask[i] = v
            sum += v
        }
        // No debug-overlay UI yet (that's Step 29) — a logged average
        // confidence is this step's verification signal per the plan: a
        // clearly-a-person frame should read well above 0, a clearly-empty
        // frame well below whatever "well above" turns out to mean on a
        // real device — establish that baseline from logcat while testing.
        Log.d(TAG, "segment: avg person-confidence=${sum / mask.size}")
        mask
    }

    private fun bitmapToInputBuffer(bitmap: Bitmap): ByteBuffer {
        val buffer = ByteBuffer
            .allocateDirect(INPUT_SIZE * INPUT_SIZE * 3 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        bitmap.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        for (pixel in pixels) {
            buffer.putFloat(((pixel ushr 16) and 0xFF) / 255f)
            buffer.putFloat(((pixel ushr 8) and 0xFF) / 255f)
            buffer.putFloat((pixel and 0xFF) / 255f)
        }
        buffer.rewind()
        return buffer
    }

    suspend fun close() = model.evict()
}
