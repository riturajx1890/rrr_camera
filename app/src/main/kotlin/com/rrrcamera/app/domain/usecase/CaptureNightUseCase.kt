package com.rrrcamera.app.domain.usecase

import com.rrrcamera.app.camera.NightMerge
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.ml.NightDenoiser

/**
 * Classical multi-frame night capture: [frameCount] sequential captures at
 * the SAME exposure (no bracketing, unlike HDR — see CaptureHdrUseCase),
 * aligned and merged (see NightMerge) to reduce noise beyond what a single
 * low-light frame can, then optionally passed through [nightDenoiser]
 * (Step 32 — MIRNet) to clean up residual color blotching the classical
 * merge alone can't fully remove.
 *
 * [nightDenoiser] is nullable rather than always required: there's only
 * one MIRNet variant in use (no separate int8/fp32 precision tiers to pick
 * between the way the plan originally envisioned), so
 * DeviceCapability-based tier-gating here means skipping the extra ML pass
 * entirely on low-tier devices — see MainActivity, which only constructs a
 * real NightDenoiser for MID/HIGH tier. Skipping it still leaves the real,
 * useful classical-merge-only result, not a broken capture.
 */
class CaptureNightUseCase(
    private val cameraRepository: CameraRepository,
    private val galleryRepository: GalleryRepository,
    private val nightDenoiser: NightDenoiser?
) {
    suspend operator fun invoke(frameCount: Int): Result<MediaItem.Photo> = runCatching {
        require(frameCount >= 2) { "Night capture needs at least 2 frames, got $frameCount" }

        val uris = (0 until frameCount).map { i ->
            cameraRepository.capturePhoto("RRR_NIGHT_${i}_${System.currentTimeMillis()}").getOrThrow()
        }

        val keptUri = uris.first()
        val extraUris = uris.drop(1)

        // finally, not just sequential calls after the merge: if reading a
        // bitmap or merging throws partway (an OutOfMemoryError holding up
        // to 12 full-resolution frames at once — plus their aligned
        // copies, see NightMerge's own memory note — was a real cause
        // on-device), the rest of the burst must still get cleaned up —
        // otherwise a failed merge leaves the whole burst sitting in the
        // gallery instead of one result, which is worse than just losing
        // the noise-reduction enhancement.
        try {
            val exifOrientation = galleryRepository.readExifOrientation(keptUri)
            val frames = uris.map { galleryRepository.readPhotoBitmap(it) }
            val merged = NightMerge.merge(frames)
            val finalPhoto = nightDenoiser?.denoise(merged) ?: merged
            galleryRepository.overwritePhoto(keptUri, finalPhoto, exifOrientation, cameraRepository.config.value.jpegQuality)
        } finally {
            // Only the merged (first) shot is meant to land in the gallery
            // — the rest of the burst was only ever input to the merge. If
            // the merge above failed, keptUri still holds its original
            // (single-frame, non-merged) capture, a reasonable fallback
            // rather than nothing.
            for (uri in extraUris) {
                galleryRepository.deletePhoto(uri)
            }
        }

        galleryRepository.readPhoto(keptUri)
    }
}
