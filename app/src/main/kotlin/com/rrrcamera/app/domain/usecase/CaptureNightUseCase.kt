package com.rrrcamera.app.domain.usecase

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.rrrcamera.app.camera.NightMerge
import com.rrrcamera.app.camera.pixelSpace
import com.rrrcamera.app.camera.nightFramesThatFit
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.ml.NightDenoiser
import com.rrrcamera.app.profiles.BaseFilter
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private const val TAG = "CaptureNight"

// DeviceCameraCache's name for it, and Camera2's CameraExtensionCharacteristics.EXTENSION_NIGHT.
private const val NIGHT_EXTENSION = "NIGHT"
private const val EXTENSION_NIGHT = 4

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
 *
 * [maxFrames] caps the burst per tier (LOW: 4): the merge still holds one
 * pixel array per frame. Frames are decoded one at a time, so N full-res
 * bitmaps are never alive at once (design doc 03 P5); the tiled merge that
 * removes the per-frame arrays is plan Phase 5.
 *
 * Every frame is pending (never visible in the gallery). Only the merged
 * first frame is published; the rest are deleted whatever happens,
 * including a burst that fails halfway.
 */
class CaptureNightUseCase(
    private val cameraRepository: CameraRepository,
    private val galleryRepository: GalleryRepository,
    private val nightDenoiser: NightDenoiser?,
    private val maxFrames: Int
) {
    suspend operator fun invoke(frameCount: Int, filter: BaseFilter? = null): Result<MediaItem.Photo> = runCatching {
        // The phone maker's own Night engine when this camera offers it
        // (image-quality plan U-Ext.2): one capture, merged inside the HAL.
        // Any failure falls back to rrr's burst merge below (U-Ext.3) — the
        // Night screen is the same either way.
        if (NIGHT_EXTENSION in cameraRepository.config.value.extensions) {
            val look: (suspend (Bitmap) -> Bitmap)? = if (filter.isLook()) { photo -> applyLook(photo, filter) } else null
            cameraRepository.capturePendingExtensionPhoto("RRR_NIGHT_${System.currentTimeMillis()}", EXTENSION_NIGHT, look)
                .onSuccess { uri -> return@runCatching galleryRepository.publishOrDiscard(uri) }
                .onFailure { Log.w(TAG, "vendor Night extension failed, using rrr's merge: ${it.message}") }
        }

        val count = frameCount.coerceAtMost(maxFrames)
        require(count >= 2) { "Night capture needs at least 2 frames, got $count" }

        val captured = mutableListOf<Uri>()
        var kept: Uri? = null
        try {
            repeat(count) { i ->
                captured += cameraRepository.capturePendingPhoto("RRR_NIGHT_${i}_${System.currentTimeMillis()}").getOrThrow()
            }
            val reference = captured.first()
            val exifOrientation = galleryRepository.readExifOrientation(reference)

            // If decoding or merging fails (an OutOfMemoryError on large
            // bursts was a real cause on-device), the reference frame is saved
            // as it is — better than losing the shot.
            val merged = stageOrNull("night merge") {
                val first = galleryRepository.readPhotoBitmap(reference)
                val width = first.width
                val height = first.height
                val space = first.pixelSpace()
                val framePixels = mutableListOf(NightMerge.pixelsOf(first))
                val fit = nightFramesThatFit(captured.size, width * height * 4L, availableHeapBytes())
                if (fit < captured.size) Log.w(TAG, "night merge: heap fits $fit of ${captured.size} frames")
                check(fit >= 2) { "not enough heap for a second frame" }
                captured.subList(1, fit).forEach { uri ->
                    framePixels += NightMerge.pixelsOf(galleryRepository.readPhotoBitmap(uri))
                }
                NightMerge.merge(framePixels, width, height, space)
            }
            var processed: Bitmap? = merged?.let { m ->
                val denoised = nightDenoiser?.let { denoiser -> stageOrNull("night denoise") { denoiser.denoise(m) } }
                if (denoised != null && denoised !== m) m.recycle()
                denoised ?: m
            }
            // A failed merge still gets the chosen look on the reference frame.
            if (processed == null && filter.isLook()) processed = stageOrNull("decode reference") { galleryRepository.readPhotoBitmap(reference) }
            processed?.let { applyLook(it, filter) }?.let { finalPhoto ->
                galleryRepository.overwritePhoto(reference, finalPhoto, exifOrientation, cameraRepository.config.value.jpegQuality)
                finalPhoto.recycle()
            }
            kept = reference
            galleryRepository.publishOrDiscard(reference)
        } finally {
            withContext(NonCancellable) {
                captured.filter { it != kept }.forEach { galleryRepository.discard(it) }
            }
        }
    }

    private fun availableHeapBytes(): Long {
        val runtime = Runtime.getRuntime()
        return runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
    }
}
