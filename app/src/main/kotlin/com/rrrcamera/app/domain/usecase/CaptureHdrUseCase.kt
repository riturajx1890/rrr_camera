package com.rrrcamera.app.domain.usecase

import com.rrrcamera.app.camera.HdrMerge
import com.rrrcamera.app.camera.hdrBracketSteps
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.profiles.BaseFilter
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// ±2 EV around the current exposure, converted with the device's real
// CONTROL_AE_COMPENSATION_STEP and clamped symmetrically — see hdrBracketSteps.
private const val BRACKET_EV = 2f

// Camera2's AE needs a few frames to actually converge on a new exposure
// compensation target before a capture reflects it. Still a fixed delay for
// now; waiting on CONTROL_AE_STATE per bracket is design doc 03 §3.2.2
// algorithm B (plan Phase 4.4).
private const val AE_SETTLE_DELAY_MS = 400L

/**
 * Auto exposure bracketing + classical exposure fusion (see HdrMerge) —
 * captures 3 frames of the same static scene at under/normal/over exposure
 * and blends them into one higher-dynamic-range photo.
 *
 * This is 3 sequential captures, not a single burst request: a burst with
 * different compensation values gives AE no time to converge per frame
 * (design doc 03 §3.2.2), so it needs a still scene for about a second.
 *
 * Bracketing goes through CameraRepository.setExposureCompensation, the
 * same shared state ExposureSlider reads — so the slider visibly sweeps
 * under → normal → over → back during capture: an honest "hold still" signal.
 *
 * The brackets stay in memory as JPEG bytes and are never saved; only the
 * fused photo is, with the normal frame's EXIF.
 */
class CaptureHdrUseCase(
    private val cameraRepository: CameraRepository,
    private val galleryRepository: GalleryRepository
) {
    suspend fun acquire(filter: BaseFilter? = null): PendingShot {
        val config = cameraRepository.config.value
        val base = config.exposureCompensation
        val quality = config.jpegQuality
        val displayName = "RRR_HDR_${System.currentTimeMillis()}"
        val (under, over) = hdrBracketSteps(base, config.exposureStep, config.exposureMin, config.exposureMax, BRACKET_EV)

        // The EV range leaves no room for a bracket: a plain shot.
        if (under == base && over == base) {
            val normal = cameraRepository.captureFrame()
            return PendingShot { CaptureOutcome(galleryRepository.saveWithLook(displayName, normal, filter, quality)) }
        }

        val frames = try {
            listOf(under, base, over).map { steps -> captureAt(steps) }
        } finally {
            withContext(NonCancellable) { cameraRepository.setExposureCompensation(base) }
        }
        val (underJpeg, normalJpeg, overJpeg) = frames

        return PendingShot {
            // If decoding or fusing fails (an OutOfMemoryError holding 3
            // full-resolution frames at once was a real cause on-device), the
            // normal frame is saved — better than losing the shot.
            val fused = stageOrNull("HDR fuse") {
                val decoded = listOf(underJpeg, normalJpeg, overJpeg).map { decodeFrame(it) }
                try {
                    HdrMerge.fuse(decoded)
                } finally {
                    decoded.forEach { it.recycle() }
                }
            }
            val photo = if (fused != null) {
                galleryRepository.saveProcessed(displayName, applyLook(fused, filter), exifSource = normalJpeg, jpegQuality = quality)
            } else {
                galleryRepository.saveWithLook(displayName, normalJpeg, filter, quality)
            }
            CaptureOutcome(photo)
        }
    }

    suspend operator fun invoke(filter: BaseFilter? = null): Result<CaptureOutcome> = runCatching { acquire(filter).process() }

    private suspend fun captureAt(exposureSteps: Int): ByteArray {
        cameraRepository.setExposureCompensation(exposureSteps)
        delay(AE_SETTLE_DELAY_MS)
        return cameraRepository.captureFrame()
    }
}
