package com.rrrcamera.app.domain.usecase

import android.graphics.Bitmap
import android.net.Uri
import com.rrrcamera.app.camera.HdrMerge
import com.rrrcamera.app.camera.hdrBracketSteps
import com.rrrcamera.app.data.model.MediaItem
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
 * (design doc 03 §3.2.2), so it needs roughly 1-2 seconds and a genuinely
 * still scene — unlike Night Mode's burst (a different feature, built for
 * handheld low-light shots).
 *
 * Bracketing goes through CameraRepository.setExposureCompensation, the
 * same shared state ExposureSlider reads — so the slider visibly sweeps
 * under → normal → over → back to normal during capture. That's left as-is
 * rather than hidden: it's a real, honest signal to the user that a
 * multi-frame capture is in progress and to hold still, the same way a
 * burst-capture indicator would.
 *
 * All three frames are pending (never visible in the gallery); only the
 * fused normal frame is published, and the brackets are deleted whatever
 * happens.
 */
class CaptureHdrUseCase(
    private val cameraRepository: CameraRepository,
    private val galleryRepository: GalleryRepository
) {
    suspend operator fun invoke(filter: BaseFilter? = null): Result<MediaItem.Photo> = runCatching {
        val config = cameraRepository.config.value
        val base = config.exposureCompensation
        val (under, over) = hdrBracketSteps(base, config.exposureStep, config.exposureMin, config.exposureMax, BRACKET_EV)

        val captured = mutableListOf<Uri>()
        var kept: Uri? = null
        try {
            if (under == base && over == base) {
                // The EV range leaves no room for a bracket: a plain shot.
                val normalUri = captureAt(base, "RRR_HDR_${System.currentTimeMillis()}").also { captured += it }
                applyLookToSaved(normalUri, null, filter, config.jpegQuality)
                kept = normalUri
                return@runCatching galleryRepository.publishOrDiscard(normalUri)
            }

            val underUri = captureAt(under, "RRR_HDR_UNDER_${System.currentTimeMillis()}").also { captured += it }
            val normalUri = captureAt(base, "RRR_HDR_${System.currentTimeMillis()}").also { captured += it }
            val overUri = captureAt(over, "RRR_HDR_OVER_${System.currentTimeMillis()}").also { captured += it }

            // If reading or fusing fails (an OutOfMemoryError holding 3
            // full-resolution frames at once was a real cause on-device), the
            // normal frame is saved as it is — better than losing the shot.
            val exifOrientation = galleryRepository.readExifOrientation(normalUri)
            val fused = stageOrNull("HDR fuse") {
                val frames = listOf(underUri, normalUri, overUri).map { galleryRepository.readPhotoBitmap(it) }
                try {
                    HdrMerge.fuse(frames)
                } finally {
                    frames.forEach { it.recycle() }
                }
            }
            // Not fused (brackets didn't line up, or the stage failed): the
            // normal frame is kept, still with the chosen look.
            applyLookToSaved(normalUri, fused, filter, config.jpegQuality, exifOrientation)
            kept = normalUri
            galleryRepository.publishOrDiscard(normalUri)
        } finally {
            withContext(NonCancellable) {
                cameraRepository.setExposureCompensation(base)
                captured.filter { it != kept }.forEach { galleryRepository.discard(it) }
            }
        }
    }

    /**
     * Writes [processed] (or, when there's none, the saved frame itself if a
     * look is chosen) back to [uri] with [filter] applied. Nothing to do for
     * an unprocessed shot with no look.
     */
    private suspend fun applyLookToSaved(uri: Uri, processed: Bitmap?, filter: BaseFilter?, jpegQuality: Int, orientation: Int? = null) {
        val source = processed ?: if (filter.isLook()) stageOrNull("decode") { galleryRepository.readPhotoBitmap(uri) } else null
        source ?: return
        val exifOrientation = orientation ?: galleryRepository.readExifOrientation(uri)
        val finalPhoto = applyLook(source, filter)
        galleryRepository.overwritePhoto(uri, finalPhoto, exifOrientation, jpegQuality)
        finalPhoto.recycle()
    }

    private suspend fun captureAt(exposureSteps: Int, displayName: String): Uri {
        cameraRepository.setExposureCompensation(exposureSteps)
        delay(AE_SETTLE_DELAY_MS)
        return cameraRepository.capturePendingPhoto(displayName).getOrThrow()
    }
}
