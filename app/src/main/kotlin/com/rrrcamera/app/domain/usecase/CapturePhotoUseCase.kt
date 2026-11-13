package com.rrrcamera.app.domain.usecase

import android.graphics.Bitmap
import android.util.Log
import com.rrrcamera.app.camera.CleanPhoto
import com.rrrcamera.app.camera.NightMerge
import com.rrrcamera.app.camera.ZoomMath
import com.rrrcamera.app.camera.ZoomMerge
import com.rrrcamera.app.camera.createArgbBitmap
import com.rrrcamera.app.camera.forRowBands
import com.rrrcamera.app.camera.pixelSpace
import com.rrrcamera.app.camera.superResApplies
import com.rrrcamera.app.core.utils.DeviceCameraCache
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.Lens
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.ml.SkinSegmenter
import com.rrrcamera.app.ml.SuperResEngine
import com.rrrcamera.app.profiles.BaseFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "CapturePhoto"

// Multi-frame zoom (plan PLAN_SKIN_AND_ZOOM Z1.2): from this much digital
// zoom beyond the lens in use, with this many frames. False to compare without.
private const val ZOOM_MERGE_ENABLED = true
internal const val ZOOM_MERGE_MIN_DIGITAL = 1.4f
internal const val ZOOM_MERGE_FRAMES = 6
private const val ZOOM_BAND_ROWS = 128

/**
 * A plain photo: one frame, then clean-up → [superResEngine]? → the chosen
 * look, and one save with the camera's EXIF.
 *
 * [superResEngine] is null on LOW tier (see AppContainer). It only runs when the shot is a digital crop of at
 * least SUPER_RES_MIN_DIGITAL_ZOOM of the lens that's open: SuperResEngine
 * always outputs 1600x1200, so below that the crop already has more real
 * pixels and upscaling could only lower the resolution (design doc 03 §3.3).
 * A zoom ratio that lands on a real physical lens never qualifies.
 */
class CapturePhotoUseCase(
    private val cameraRepository: CameraRepository,
    private val galleryRepository: GalleryRepository,
    private val superResEngine: SuperResEngine?,
    private val skinSegmenter: SkinSegmenter? = null
) {
    /**
     * Takes the frame; the returned shot processes and saves it. At
     * [ZOOM_MERGE_MIN_DIGITAL] or more digital zoom it takes a short burst
     * instead, merged at sub-pixel offsets (plan PLAN_SKIN_AND_ZOOM Z1.2).
     */
    suspend fun acquire(filter: BaseFilter?): PendingShot {
        if (ZOOM_MERGE_ENABLED && digitalZoom(cameraRepository.config.value) >= ZOOM_MERGE_MIN_DIGITAL) {
            return zoomShotFrom(cameraRepository.captureBurst(ZOOM_MERGE_FRAMES), filter)
        }
        return shotFrom(cameraRepository.captureFrame(), filter)
    }

    /** A digital-zoom shot from a burst: merged, then developed like any photo. Any failure saves the first frame alone. */
    private fun zoomShotFrom(frames: List<ByteArray>, filter: BaseFilter?): PendingShot {
        if (frames.size < 2) return shotFrom(frames.first(), filter)
        val displayName = "RRR_${System.currentTimeMillis()}"
        val quality = cameraRepository.config.value.jpegQuality
        val superRes = superResStep(cameraRepository.config.value)
        val skin = skinSegmenter.takeIf { cameraRepository.facesInView > 0 }
        return PendingShot(heldBytes(frames)) {
            val merged = stageOrNull("zoom merge") { mergeZoomFrames(frames) }
            val photo = if (merged != null) {
                galleryRepository.saveProcessed(displayName, develop(merged, superRes, skin, filter, displayName), exifSource = frames.first(), jpegQuality = quality)
            } else {
                galleryRepository.saveDeveloped(displayName, frames.first(), quality) { decoded -> develop(decoded, superRes, skin, filter, displayName) }
            }
            CaptureOutcome(photo)
        }
    }

    /**
     * The burst merged onto its first frame: each other frame is aligned to a
     * fraction of a pixel and added, one at a time (only one extra frame's
     * pixels are ever held), leaving out whatever moved.
     */
    private suspend fun mergeZoomFrames(frames: List<ByteArray>): Bitmap {
        val first = decodeFrame(frames.first())
        val width = first.width
        val height = first.height
        val space = first.pixelSpace()
        val reference = NightMerge.pixelsOf(first)
        val accumulator = ZoomMerge.Accumulator(reference, width, height)
        frames.drop(1).forEachIndexed { k, jpeg ->
            val decoded = decodeFrame(jpeg)
            if (decoded.width != width || decoded.height != height) {
                decoded.recycle()
                return@forEachIndexed
            }
            val pixels = NightMerge.pixelsOf(decoded)
            val (dx, dy) = withContext(Dispatchers.Default) { ZoomMerge.estimateShift(reference, pixels, width, height) }
            Log.i(TAG, "zoom frame ${k + 2}: shift ${"%.2f".format(dx)}, ${"%.2f".format(dy)} px")
            forRowBands(height, ZOOM_BAND_ROWS) { y0, y1 -> accumulator.addRows(pixels, dx, dy, y0, y1) }
        }
        // The result goes into the reference's own array: each pixel only reads itself first.
        forRowBands(height, ZOOM_BAND_ROWS) { y0, y1 -> accumulator.resultRows(reference, y0, y1) }
        return createArgbBitmap(reference, width, height, space)
    }

    /** A frame for CaptureAutoHdrUseCase to inspect before it decides what to take. */
    suspend fun captureTrialFrame(): ByteArray = cameraRepository.captureFrame()

    /** The processing half for a frame already taken. */
    fun shotFrom(jpeg: ByteArray, filter: BaseFilter?): PendingShot {
        // Everything the stages need is read now, at the shutter, not when processing runs later.
        val displayName = "RRR_${System.currentTimeMillis()}"
        val config = cameraRepository.config.value
        val superRes = superResStep(config)
        val quality = config.jpegQuality
        // Skin work only when the camera saw a face at the shutter (S2): no cost on other shots.
        val skin = skinSegmenter.takeIf { cameraRepository.facesInView > 0 }
        return PendingShot(jpeg.size.toLong()) {
            CaptureOutcome(galleryRepository.saveDeveloped(displayName, jpeg, quality) { decoded -> develop(decoded, superRes, skin, filter, displayName) })
        }
    }

    /**
     * Every photo gets the clean-up (CleanPhoto: denoise + mid-tone lift):
     * on the vivo the stock camera's photos were ~9× cleaner in the shadows
     * and brighter, with the same real detail (owner decision 2026-10-24,
     * kept over passthrough in Phase 4.3). A stage that fails is skipped.
     */
    private suspend fun develop(decoded: Bitmap, superRes: SuperResStep?, skin: SkinSegmenter?, filter: BaseFilter?, name: String): Bitmap {
        var photo = decoded
        // S2/S3: find the skin on the uncleaned frame, then let the clean-up
        // treat it gently (and lift a backlit face). Debug builds also save
        // the mask as an overlay for checking by eye. If the model fails,
        // the photo gets the plain clean-up.
        val skinPlan = skin?.let { segmenter ->
            stageOrNull("skin") { segmenter.analyse(photo) }?.also { plan -> segmenter.saveDebugOverlay(photo, plan.mask, name) }
        }
        stageOrNull("clean", needsBytes = CLEAN_BYTES_PER_PIXEL * photo.width * photo.height) { CleanPhoto.apply(photo, skinPlan) }?.let { cleaned -> photo = replace(photo, cleaned) }
        if (superRes != null) {
            stageOrNull("super-res") { superRes.engine.upscaleNative(photo, superRes.digitalZoom) }?.let { upscaled -> photo = replace(photo, upscaled) }
        }
        return applyLook(photo, filter)
    }

    private fun replace(old: Bitmap, new: Bitmap): Bitmap {
        if (new !== old) old.recycle()
        return new
    }

    suspend operator fun invoke(filter: BaseFilter?): Result<CaptureOutcome> = runCatching { acquire(filter).process() }

    /** Super-resolution for this shot, read at the shutter: only past [superResApplies]' zoom, and only when the engine exists (off by default, plan Phase 5.3). */
    private fun superResStep(config: CameraConfig): SuperResStep? {
        val engine = superResEngine ?: return null
        val zoom = digitalZoom(config)
        return if (superResApplies(zoom)) SuperResStep(engine, zoom) else null
    }

    private class SuperResStep(val engine: SuperResEngine, val digitalZoom: Float)

    /** How far the shot is cropped beyond the physical lens that's open (1 = no digital zoom). */
    private fun digitalZoom(config: CameraConfig): Float {
        if (config.lens == Lens.FRONT) return 1f
        return ZoomMath.relativeZoom(config.zoomRatio, ZoomMath.lensRatio(config.activeCameraId, DeviceCameraCache.backLenses))
    }
}
