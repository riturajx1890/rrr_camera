package com.rrrcamera.app.domain.usecase

import android.graphics.Bitmap
import com.rrrcamera.app.camera.BokehBlur
import com.rrrcamera.app.camera.SkinToneCorrection
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.ml.DepthEstimator
import com.rrrcamera.app.ml.SegmentationEngine
import com.rrrcamera.app.profiles.BaseFilter
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ML_MODEL_SIZE = 256

/** [depthPreview] is null when the ML stages failed and the photo was saved without blur. */
data class PortraitCaptureResult(val photo: MediaItem.Photo, val depthPreview: Bitmap?)

/**
 * Combines Step 26's segmentation mask and Step 27's depth map into a
 * per-pixel blur amount, protects skin tone (Step 28), and applies a
 * graduated background blur (BokehBlur) — either as the full capture flow
 * (invoke) or against an already-obtained bitmap (blurBackground, also
 * what the unit tests exercise indirectly through computeBlurAmount).
 */
class CapturePortraitUseCase(
    private val cameraRepository: CameraRepository,
    private val galleryRepository: GalleryRepository,
    private val segmentationEngine: SegmentationEngine,
    private val depthEstimator: DepthEstimator
) {
    /**
     * Captures a photo, blurs its background, saves the result, and
     * returns it alongside a debug depth-map preview (PortraitDepthOverlay
     * — Step 29). [bokehIntensity] is 0..1, where 1 is the full graduated
     * blur computeBlurAmount produces and 0 is no blur at all — see
     * PortraitBokehSlider for the f-stop framing on top of this.
     */
    suspend operator fun invoke(bokehIntensity: Float = 1f, filter: BaseFilter? = null): Result<PortraitCaptureResult> = runCatching {
        val displayName = "RRR_PORTRAIT_${System.currentTimeMillis()}"
        val uri = cameraRepository.capturePendingPhoto(displayName).getOrThrow()
        try {
            val exifOrientation = galleryRepository.readExifOrientation(uri)
            val original = galleryRepository.readPhotoBitmap(uri)

            // If a model or the blur fails (OOM included), the plain photo is
            // saved — the fallback rule in design doc 03 §3.3.
            val result = stageOrNull("portrait") {
                val mask = segmentationEngine.segment(original)
                val depth = depthEstimator.estimateDepth(original)
                process(original, mask, depth, bokehIntensity) to depth
            }
            var depthPreview: Bitmap? = null
            // The chosen look goes on last, over the blur — or over the plain
            // photo when the portrait stage failed.
            val processed = result?.first ?: original.takeIf { filter.isLook() }
            if (processed != null) {
                val finalPhoto = applyLook(processed, filter)
                galleryRepository.overwritePhoto(uri, finalPhoto, exifOrientation, cameraRepository.config.value.jpegQuality)
                if (finalPhoto !== original) finalPhoto.recycle()
            }
            result?.let { (_, depth) -> depthPreview = depthToPreviewBitmap(depth, ML_MODEL_SIZE, ML_MODEL_SIZE) }
            if (!original.isRecycled) original.recycle()
            PortraitCaptureResult(galleryRepository.publishOrDiscard(uri), depthPreview)
        } catch (e: Throwable) {
            galleryRepository.discard(uri)
            throw e
        }
    }

    /** Lower-level helper for processing an already-obtained bitmap directly, without going through a camera capture. */
    suspend fun blurBackground(photo: Bitmap, bokehIntensity: Float = 1f): Bitmap = withContext(Dispatchers.Default) {
        val mask = segmentationEngine.segment(photo)
        val depth = depthEstimator.estimateDepth(photo)
        process(photo, mask, depth, bokehIntensity)
    }

    // Seconds of CPU on a 16 MP photo — always on Default, never the
    // caller's thread (this used to run on Main; design doc 03 P1).
    private suspend fun process(photo: Bitmap, mask: FloatArray, depth: FloatArray, bokehIntensity: Float): Bitmap = withContext(Dispatchers.Default) {
        val blurAmount = computeBlurAmount(mask, depth).scaledBy(bokehIntensity)
        // Step 28: never blur skin-classified pixels, so the blur pass
        // can't bleed background color onto the subject's actual tone at
        // the mask's soft edges (hair, jaw).
        SkinToneCorrection.protectSkinFromBlur(photo, mask, blurAmount, ML_MODEL_SIZE, ML_MODEL_SIZE)
        SkinToneCorrection.logSkinToneReading(photo, mask, ML_MODEL_SIZE, ML_MODEL_SIZE)
        BokehBlur.apply(photo, blurAmount, maskWidth = ML_MODEL_SIZE, maskHeight = ML_MODEL_SIZE)
    }

    private fun FloatArray.scaledBy(factor: Float): FloatArray =
        if (factor == 1f) this else FloatArray(size) { (this[it] * factor).coerceIn(0f, 1f) }

    /** Grayscale visualization of the raw depth map — brighter = nearer (MiDaS's own convention, unchanged). */
    private fun depthToPreviewBitmap(depth: FloatArray, width: Int, height: Int): Bitmap {
        var min = Float.MAX_VALUE
        var max = -Float.MAX_VALUE
        for (d in depth) {
            if (d < min) min = d
            if (d > max) max = d
        }
        val range = (max - min).coerceAtLeast(1e-6f)
        val pixels = IntArray(depth.size) { i ->
            val gray = (((depth[i] - min) / range) * 255f).roundToInt().coerceIn(0, 255)
            (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return bitmap
    }
}

/**
 * Builds a per-pixel blur-strength map (0 = stays sharp, 1 = full
 * background blur) from a segmentation mask and depth map of the same
 * size. Subject pixels (mask confidence > 0.5, averaged to estimate the
 * subject's own depth plane) always stay sharp. Background pixels graduate
 * by how far their depth sits from that subject depth — something just
 * behind the subject blurs less than the far wall behind it, rather than
 * every non-subject pixel getting the same flat blur amount. That
 * graduation is the actual point of this step, per the plan's own goal
 * ("blur radius correctly graduated by distance... not just a flat mask
 * cutout").
 *
 * A top-level function rather than a CapturePortraitUseCase method
 * deliberately — it doesn't touch any of CapturePortraitUseCase's
 * collaborators (all of which need a real Android Context or CameraX
 * session to construct), so keeping it free-standing makes it directly
 * unit-testable on the JVM without any of them.
 */
internal fun computeBlurAmount(mask: FloatArray, depth: FloatArray): FloatArray {
    require(mask.size == depth.size) { "mask and depth must be the same size, got ${mask.size} and ${depth.size}" }

    var subjectDepthSum = 0f
    var subjectCount = 0
    var minDepth = Float.MAX_VALUE
    var maxDepth = -Float.MAX_VALUE
    for (i in depth.indices) {
        if (depth[i] < minDepth) minDepth = depth[i]
        if (depth[i] > maxDepth) maxDepth = depth[i]
        if (mask[i] > 0.5f) {
            subjectDepthSum += depth[i]
            subjectCount++
        }
    }
    // No confidently-a-person pixels (e.g. an empty scene) — fall back to
    // the nearest depth value as "subject depth" so the formula below
    // stays well-defined instead of producing NaN from dividing by a
    // zero-sized range.
    val subjectDepth = if (subjectCount > 0) subjectDepthSum / subjectCount else maxDepth
    val depthRange = (subjectDepth - minDepth).coerceAtLeast(1e-6f)

    return FloatArray(mask.size) { i ->
        // MiDaS's depth is INVERSE (higher = nearer) — relDepth is 1.0
        // exactly at the subject's own depth plane and falls toward 0.0 at
        // the single farthest point in the frame.
        val relDepth = ((depth[i] - minDepth) / depthRange).coerceIn(0f, 1f)
        val depthBlur = 1f - relDepth
        ((1f - mask[i]) * depthBlur).coerceIn(0f, 1f)
    }
}
