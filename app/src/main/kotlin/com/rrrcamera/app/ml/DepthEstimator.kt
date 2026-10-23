package com.rrrcamera.app.ml

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.rrrcamera.app.data.datasource.MlEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "DepthEstimator"
private const val MODEL_ASSET = "models/midas_v2_small.tflite"
private const val INPUT_SIZE = 256

/**
 * MiDaS v2.1 small (MIT license, isl-org/MiDaS) via LiteRT — monocular
 * depth estimation. Model file downloaded and verified (real TFLite
 * FlatBuffer signature) from the project's official GitHub release
 * (github.com/isl-org/MiDaS/releases/download/v2_1/model_opt.tflite,
 * confirmed via that release's own asset listing to be the small variant's
 * TFLite export, ~63MB — the *.pt/.onnx/.pb "model-small-*" assets in the
 * same release are all a similar size, vs. ~400MB+ for the full model).
 *
 * MiDaS outputs INVERSE relative depth (higher value = nearer the camera),
 * not absolute distance and not in any physical unit — standard for this
 * model family, and sufficient for portrait bokeh, which only needs
 * relative near/far ordering to graduate blur radius, not true metric depth.
 *
 * Input preprocessing (see [bitmapToInputBuffer]): plain [0,1] RGB, no
 * ImageNet mean/std normalization. This could NOT be independently
 * confirmed against this exact model file — the isl-org/MiDaS repo's own
 * mobile/android folder turned out to be leftover generic TFLite
 * classification-demo scaffolding (unrelated `ClassifierFloatMobileNet`
 * boilerplate), not real MiDaS-specific preprocessing code, so there was no
 * authoritative source to check. [0,1] matches how the (confirmed-correct)
 * segmentation model expects its input and is the common convention for
 * mobile-optimized TFLite exports that bake normalization into the graph
 * itself. If on-device output looks wrong (inverted, flat, noisy), the
 * first thing to try is ImageNet normalization instead: mean
 * [0.485, 0.456, 0.406], std [0.229, 0.224, 0.225] per channel.
 *
 * Output tensor shape is read at runtime rather than hardcoded, for the
 * same reason — sources disagreed on whether it's single-channel
 * (256x256x1) or replicates depth across 3 channels (256x256x3).
 */
class DepthEstimator(context: Context, numThreads: Int) {
    // Loaded on first use, one inference at a time — see ModelHost.
    private val model = ModelHost {
        MlEngine.loadInterpreter(context.applicationContext, MODEL_ASSET, numThreads).also {
            Log.d(TAG, "MiDaS output shape=${it.getOutputTensor(0).shape().joinToString()}")
        }
    }

    /**
     * Returns a 256x256 FloatArray, row-major, inverse relative depth per
     * pixel (higher = nearer). Not normalized to any fixed range — callers
     * that need [0,1] should normalize using their own observed min/max,
     * since MiDaS's raw output range varies per scene.
     */
    suspend fun estimateDepth(input: Bitmap): FloatArray = withContext(Dispatchers.Default) {
        val resized = Bitmap.createScaledBitmap(input, INPUT_SIZE, INPUT_SIZE, true)
        val inputBuffer = bitmapToInputBuffer(resized)
        model.lease { interpreter ->
            val outputShape = interpreter.getOutputTensor(0).shape()
            // [1, height, width, channels] has 4 entries; anything else (e.g.
            // [1, height, width]) means channels is implicitly 1.
            val outputChannels = if (outputShape.size == 4) outputShape[3] else 1
            val outputBuffer = ByteBuffer
                .allocateDirect(INPUT_SIZE * INPUT_SIZE * outputChannels * Float.SIZE_BYTES)
                .order(ByteOrder.nativeOrder())

            interpreter.run(inputBuffer, outputBuffer)

            outputBuffer.rewind()
            val depth = FloatArray(INPUT_SIZE * INPUT_SIZE)
            for (i in depth.indices) {
                // Channel 0 only. If the model replicates depth across
                // channels they're identical; if it's multi-channel for some
                // other undocumented reason, channel 0 is still the most
                // defensible single value without more specific documentation.
                depth[i] = outputBuffer.getFloat(i * outputChannels * Float.SIZE_BYTES)
            }
            depth
        }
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
