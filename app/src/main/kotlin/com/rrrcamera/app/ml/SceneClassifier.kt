package com.rrrcamera.app.ml

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.rrrcamera.app.data.datasource.MlEngine
import com.rrrcamera.app.data.model.SceneType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "SceneClassifier"
private const val MODEL_ASSET = "models/scene_classifier.tflite"
private const val LABELS_ASSET = "labels/imagenet_labels.txt"
private const val INPUT_SIZE = 224
private const val LUMA_PROXY_SIZE = 32

// Below this average frame luma (0..1), the scene is classified LOW_LIGHT
// outright — a plain brightness measurement, no ML needed. Not a sourced
// number; a conservative starting point for on-device tuning.
internal const val LOW_LIGHT_LUMA_THRESHOLD = 0.12f

// Above this fraction of the frame classified as "person" by the Step 26
// segmentation mask, the scene is classified PORTRAIT_SUBJECT — reusing
// that model rather than needing a second one, since detecting "is there a
// face-filling-the-frame subject" is exactly what it already does.
internal const val PORTRAIT_MASK_COVERAGE_THRESHOLD = 0.35f

// Only categorize by EfficientNet-Lite0's top prediction when it clears
// this confidence — otherwise NONE rather than a shaky guess.
internal const val CLASSIFICATION_CONFIDENCE_THRESHOLD = 0.35f

/**
 * Scene detection is deliberately NOT one model. The plan's original
 * description — a single classifier covering
 * food/sunset/low-light/text/portrait/landscape/macro — doesn't hold up
 * technically: low-light and "portrait subject" are lighting and framing
 * conditions, not object categories an ImageNet-style classifier can
 * recognize at all. So:
 *  - low-light: a plain average-luma measurement (no ML).
 *  - portrait-subject: reuses Step 26's SegmentationEngine mask coverage,
 *    passed in by the caller (no second model needed).
 *  - food / landscape / text-document / macro: EfficientNet-Lite0 (Apache
 *    2.0, MediaPipe's own hosting, a real verified ImageNet-1000
 *    classifier — see FOOD_LABELS etc. below, all checked against the
 *    actual downloaded label file, not guessed), mapped down to those four
 *    buckets. It's a general-purpose classifier doing the part of this job
 *    it's actually capable of, not a purpose-built scene model.
 *
 * Checked in that order — low-light and portrait-subject are cheap and
 * reliable; EfficientNet only runs if neither fires.
 *
 * Not a live/continuous check — see DetectSceneUseCase for why (CameraX
 * surface-count limits on lower-tier hardware).
 */
class SceneClassifier(context: Context, numThreads: Int) {
    // Loaded on first use, one inference at a time — see ModelHost.
    private val model = ModelHost { MlEngine.loadInterpreter(context.applicationContext, MODEL_ASSET, numThreads) }
    private val labels by lazy { context.applicationContext.assets.open(LABELS_ASSET).bufferedReader().use { it.readLines() } }

    suspend fun detectScene(photo: Bitmap, personMaskCoverage: Float): SceneType = withContext(Dispatchers.Default) {
        val luma = averageLuma(photo)
        val labelCategory = if (luma < LOW_LIGHT_LUMA_THRESHOLD || personMaskCoverage > PORTRAIT_MASK_COVERAGE_THRESHOLD) {
            SceneType.NONE // skip the classifier pass entirely — the cheap signals already decided
        } else {
            val (label, confidence) = topLabel(photo)
            Log.d(TAG, "detectScene: top='$label' confidence=$confidence")
            categorizeLabel(label, confidence)
        }
        val result = resolveScene(luma, personMaskCoverage, labelCategory)
        Log.d(TAG, "detectScene: avgLuma=$luma personCoverage=$personMaskCoverage -> $result")
        result
    }

    private suspend fun topLabel(photo: Bitmap): Pair<String, Float> {
        val resized = Bitmap.createScaledBitmap(photo, INPUT_SIZE, INPUT_SIZE, true)
        val inputBuffer = bitmapToInputBuffer(resized)
        val outputBuffer = ByteBuffer
            .allocateDirect(labels.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())

        model.lease { it.run(inputBuffer, outputBuffer) }
        outputBuffer.rewind()

        var bestIndex = -1
        var bestScore = -Float.MAX_VALUE
        for (i in labels.indices) {
            val score = outputBuffer.getFloat(i * Float.SIZE_BYTES)
            if (score > bestScore) {
                bestScore = score
                bestIndex = i
            }
        }
        return labels.getOrElse(bestIndex) { "" } to bestScore
    }

    private fun averageLuma(bitmap: Bitmap): Float {
        // Downsampled — a rough scene-brightness estimate doesn't need
        // full resolution, and this runs on every capture.
        val sample = Bitmap.createScaledBitmap(bitmap, LUMA_PROXY_SIZE, LUMA_PROXY_SIZE, true)
        val pixels = IntArray(LUMA_PROXY_SIZE * LUMA_PROXY_SIZE)
        sample.getPixels(pixels, 0, LUMA_PROXY_SIZE, 0, 0, LUMA_PROXY_SIZE, LUMA_PROXY_SIZE)
        return averageLumaPixels(pixels)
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

    companion object {
        // Real, verified ImageNet-1000 label strings — checked against the
        // actual downloaded assets/labels/imagenet_labels.txt, not guessed.
        internal val FOOD_LABELS = setOf(
            "cheeseburger", "hotdog", "pizza", "burrito", "guacamole", "hot pot",
            "trifle", "ice cream", "pretzel", "broccoli", "head cabbage",
            "strawberry", "orange", "banana", "dough", "meat loaf", "soup bowl",
            "plate", "cup", "espresso", "red wine", "wine bottle", "cauliflower"
        )
        internal val LANDSCAPE_LABELS = setOf(
            "alp", "cliff", "coral reef", "geyser", "lakeside", "sandbar",
            "seashore", "valley", "volcano"
        )
        internal val TEXT_DOCUMENT_LABELS = setOf(
            "bookcase", "bookshop", "notebook", "envelope", "web site",
            "comic book", "crossword puzzle", "book jacket", "menu"
        )
        internal val MACRO_LABELS = setOf(
            "bee", "ladybug", "tiger beetle", "ground beetle", "long-horned beetle",
            "leaf beetle", "dung beetle", "rhinoceros beetle", "garden spider",
            "barn spider", "wolf spider", "black and gold garden spider",
            "spider web", "daisy", "rapeseed", "sulphur butterfly", "cabbage butterfly"
        )
    }
}

/** Pure luma average over packed-ARGB pixels — no Bitmap dependency, directly unit-testable. */
internal fun averageLumaPixels(pixels: IntArray): Float {
    if (pixels.isEmpty()) return 0f
    var sum = 0f
    for (p in pixels) {
        val r = (p ushr 16) and 0xFF
        val g = (p ushr 8) and 0xFF
        val b = p and 0xFF
        sum += (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
    }
    return sum / pixels.size
}

/** Maps EfficientNet-Lite0's top label to one of the four object-based buckets, or NONE below confidence / with no match. */
internal fun categorizeLabel(label: String, confidence: Float): SceneType {
    if (confidence < CLASSIFICATION_CONFIDENCE_THRESHOLD) return SceneType.NONE
    return when (label) {
        in SceneClassifier.FOOD_LABELS -> SceneType.FOOD
        in SceneClassifier.LANDSCAPE_LABELS -> SceneType.LANDSCAPE
        in SceneClassifier.TEXT_DOCUMENT_LABELS -> SceneType.TEXT_DOCUMENT
        in SceneClassifier.MACRO_LABELS -> SceneType.MACRO
        else -> SceneType.NONE
    }
}

/** Combines the three signals: low-light and portrait-subject (cheap, reliable) take priority over the classifier's object-based guess. */
internal fun resolveScene(luma: Float, personMaskCoverage: Float, labelCategory: SceneType): SceneType = when {
    luma < LOW_LIGHT_LUMA_THRESHOLD -> SceneType.LOW_LIGHT
    personMaskCoverage > PORTRAIT_MASK_COVERAGE_THRESHOLD -> SceneType.PORTRAIT_SUBJECT
    else -> labelCategory
}
