package com.rrrcamera.app.domain.usecase

import android.graphics.Bitmap
import com.rrrcamera.app.camera.CleanPhoto
import com.rrrcamera.app.camera.ZoomMath
import com.rrrcamera.app.camera.superResApplies
import com.rrrcamera.app.core.utils.DeviceCameraCache
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.Lens
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.ml.SuperResEngine
import com.rrrcamera.app.profiles.BaseFilter

/**
 * A plain photo: one frame, then clean-up → [superResEngine]? → the chosen
 * look, and one save with the camera's EXIF.
 *
 * [superResEngine] is nullable and tier-gated the same way NightDenoiser is
 * (see AppContainer). It only runs when the shot is a digital crop of at
 * least SUPER_RES_MIN_DIGITAL_ZOOM of the lens that's open: SuperResEngine
 * always outputs 1600x1200, so below that the crop already has more real
 * pixels and upscaling could only lower the resolution (design doc 03 §3.3).
 * A zoom ratio that lands on a real physical lens never qualifies.
 */
class CapturePhotoUseCase(
    private val cameraRepository: CameraRepository,
    private val galleryRepository: GalleryRepository,
    private val superResEngine: SuperResEngine?
) {
    /** Takes the frame; the returned shot processes and saves it. */
    suspend fun acquire(filter: BaseFilter?): PendingShot = shotFrom(cameraRepository.captureFrame(), filter)

    /** A frame for CaptureAutoHdrUseCase to inspect before it decides what to take. */
    suspend fun captureTrialFrame(): ByteArray = cameraRepository.captureFrame()

    /** The processing half for a frame already taken. */
    fun shotFrom(jpeg: ByteArray, filter: BaseFilter?): PendingShot {
        // Everything the stages need is read now, at the shutter, not when processing runs later.
        val displayName = "RRR_${System.currentTimeMillis()}"
        val config = cameraRepository.config.value
        val superRes = superResEngine.takeIf { superResApplies(digitalZoom(config)) }
        val quality = config.jpegQuality
        return PendingShot {
            val photo = develop(decodeFrame(jpeg), superRes, filter)
            CaptureOutcome(galleryRepository.saveProcessed(displayName, photo, exifSource = jpeg, jpegQuality = quality))
        }
    }

    /**
     * Every photo gets the clean-up (CleanPhoto: denoise + mid-tone lift):
     * on the vivo the stock camera's photos were ~9× cleaner in the shadows
     * and brighter, with the same real detail (owner decision 2026-10-24,
     * kept over passthrough in Phase 4.3). A stage that fails is skipped.
     */
    private suspend fun develop(decoded: Bitmap, superRes: SuperResEngine?, filter: BaseFilter?): Bitmap {
        var photo = decoded
        stageOrNull("clean") { CleanPhoto.apply(photo) }?.let { cleaned -> photo = replace(photo, cleaned) }
        if (superRes != null) {
            stageOrNull("super-res") { superRes.upscale(photo) }?.let { upscaled -> photo = replace(photo, upscaled) }
        }
        return applyLook(photo, filter)
    }

    private fun replace(old: Bitmap, new: Bitmap): Bitmap {
        if (new !== old) old.recycle()
        return new
    }

    suspend operator fun invoke(filter: BaseFilter?): Result<CaptureOutcome> = runCatching { acquire(filter).process() }

    /** How far the shot is cropped beyond the physical lens that's open (1 = no digital zoom). */
    private fun digitalZoom(config: CameraConfig): Float {
        if (config.lens == Lens.FRONT) return 1f
        return ZoomMath.relativeZoom(config.zoomRatio, ZoomMath.lensRatio(config.activeCameraId, DeviceCameraCache.backLenses))
    }
}
