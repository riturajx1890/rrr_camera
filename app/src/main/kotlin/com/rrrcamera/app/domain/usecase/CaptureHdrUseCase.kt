package com.rrrcamera.app.domain.usecase

import android.net.Uri
import com.rrrcamera.app.camera.HdrMerge
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.data.repository.GalleryRepository
import kotlinx.coroutines.delay

// Raw Camera2 AE-compensation steps, not literal EV — actual EV per step
// depends on the device's CONTROL_AE_COMPENSATION_STEP, which
// CameraEngine.setExposureCompensation already clamps against. Same units
// ExposureSlider uses.
private const val UNDER_EXPOSURE_STEPS = -4
private const val OVER_EXPOSURE_STEPS = 4

// Camera2's AE needs a few frames to actually converge on a new exposure
// compensation target before a capture reflects it. There's no public
// CameraX signal for "AE has settled" to await instead, so this is a fixed,
// pragmatic delay rather than watching CaptureResult.CONTROL_AE_STATE.
private const val AE_SETTLE_DELAY_MS = 400L

/**
 * Auto exposure bracketing + classical exposure fusion (see HdrMerge) —
 * captures 3 frames of the same static scene at under/normal/over exposure
 * and blends them into one higher-dynamic-range photo.
 *
 * This is 3 sequential CameraX captures, not a single burst request (no
 * public CameraX API takes one), so it needs roughly 1-2 seconds and a
 * genuinely still scene — unlike Night Mode's burst (a different feature,
 * built for handheld low-light shots).
 *
 * Bracketing goes through CameraRepository.setExposureCompensation, the
 * same shared state ExposureSlider reads — so the slider visibly sweeps
 * under → normal → over → back to normal during capture. That's left as-is
 * rather than hidden: it's a real, honest signal to the user that a
 * multi-frame capture is in progress and to hold still, the same way a
 * burst-capture indicator would.
 */
class CaptureHdrUseCase(
    private val cameraRepository: CameraRepository,
    private val galleryRepository: GalleryRepository
) {
    suspend operator fun invoke(): Result<MediaItem.Photo> = runCatching {
        val originalExposure = cameraRepository.config.value.exposureCompensation

        val underUri = captureAt(originalExposure + UNDER_EXPOSURE_STEPS, "RRR_HDR_UNDER_${System.currentTimeMillis()}")
        val normalUri = captureAt(originalExposure, "RRR_HDR_${System.currentTimeMillis()}")
        val overUri = captureAt(originalExposure + OVER_EXPOSURE_STEPS, "RRR_HDR_OVER_${System.currentTimeMillis()}")

        cameraRepository.setExposureCompensation(originalExposure)

        // finally, not just sequential calls after the merge: if reading a
        // bitmap, fusing, or overwriting throws partway (an
        // OutOfMemoryError holding 3 full-resolution frames at once was a
        // real cause on-device), the under/over brackets must still get
        // cleaned up — otherwise a failed merge leaves all 3 raw captures
        // sitting in the gallery instead of one result, which is worse
        // than just losing the HDR enhancement.
        try {
            val exifOrientation = galleryRepository.readExifOrientation(normalUri)
            val underBitmap = galleryRepository.readPhotoBitmap(underUri)
            val normalBitmap = galleryRepository.readPhotoBitmap(normalUri)
            val overBitmap = galleryRepository.readPhotoBitmap(overUri)

            val fused = HdrMerge.fuse(listOf(underBitmap, normalBitmap, overBitmap))
            galleryRepository.overwritePhoto(normalUri, fused, exifOrientation, cameraRepository.config.value.jpegQuality)
        } finally {
            // Only the fused (normal-exposure) shot is meant to land in the
            // gallery — the under/over brackets were only ever inputs to
            // the merge. If the merge above failed, normalUri still holds
            // its original (non-HDR) capture, which is a reasonable
            // fallback result rather than nothing.
            galleryRepository.deletePhoto(underUri)
            galleryRepository.deletePhoto(overUri)
        }

        galleryRepository.readPhoto(normalUri)
    }

    private suspend fun captureAt(exposureSteps: Int, displayName: String): Uri {
        cameraRepository.setExposureCompensation(exposureSteps)
        delay(AE_SETTLE_DELAY_MS)
        return cameraRepository.capturePhoto(displayName).getOrThrow()
    }
}
