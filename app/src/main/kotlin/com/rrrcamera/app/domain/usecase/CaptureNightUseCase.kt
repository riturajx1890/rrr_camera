package com.rrrcamera.app.domain.usecase

import android.graphics.Bitmap
import android.util.Log
import com.rrrcamera.app.camera.NightMerge
import com.rrrcamera.app.camera.nightFramesThatFit
import com.rrrcamera.app.camera.pixelSpace
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.camera.CleanPhoto
import com.rrrcamera.app.profiles.BaseFilter
import kotlin.coroutines.cancellation.CancellationException

private const val TAG = "CaptureNight"

// DeviceCameraCache's name for it, and Camera2's CameraExtensionCharacteristics.EXTENSION_NIGHT.
private const val NIGHT_EXTENSION = "NIGHT"
private const val EXTENSION_NIGHT = 4

/**
 * Night: the phone maker's own Night engine when the camera offers one
 * (image-quality plan U-Ext), otherwise rrr's merge — [frameCount] frames at
 * the SAME exposure in one burst (unlike HDR's brackets), aligned and
 * median-merged (NightMerge) to cut noise, then cleaned up like a plain
 * photo (CleanPhoto).
 *
 * [maxFrames] caps the burst per tier (LOW: 4): the merge holds one pixel
 * array per frame. The frames stay in memory as JPEG bytes and are decoded
 * one at a time, so N full-res bitmaps are never alive at once (design doc
 * 03 P5); the tiled merge that removes the per-frame arrays is Phase 5.
 * Only the merged photo is ever saved.
 */
class CaptureNightUseCase(
    private val cameraRepository: CameraRepository,
    private val galleryRepository: GalleryRepository,
    private val maxFrames: Int
) {
    suspend fun acquire(frameCount: Int, filter: BaseFilter? = null): PendingShot {
        val config = cameraRepository.config.value
        val quality = config.jpegQuality
        val displayName = "RRR_NIGHT_${System.currentTimeMillis()}"

        // One capture, merged inside the HAL. Any failure falls back to rrr's
        // burst merge below (U-Ext.3) — the Night screen is the same either way.
        if (NIGHT_EXTENSION in config.extensions) {
            try {
                val jpeg = cameraRepository.captureExtensionFrame(EXTENSION_NIGHT)
                return PendingShot { CaptureOutcome(galleryRepository.saveWithLook(displayName, jpeg, filter, quality)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "vendor Night extension failed, using rrr's merge: ${e.message}")
            }
        }

        val count = frameCount.coerceAtMost(maxFrames)
        require(count >= 2) { "Night capture needs at least 2 frames, got $count" }
        val frames = cameraRepository.captureBurst(count)
        if (frames.size < count) Log.w(TAG, "burst: ${frames.size} of $count frames arrived")

        return PendingShot {
            val reference = frames.first()
            // If decoding or merging fails (an OutOfMemoryError on large bursts
            // was a real cause on-device), the reference frame is saved — better
            // than losing the shot. A single frame can't be merged.
            val merged = if (frames.size < 2) null else stageOrNull("night merge") { merge(frames) }
            // The merge cut the noise; the same full-resolution clean-up as a
            // plain photo finishes it (denoise, mid-tone lift, sharpening).
            // MIRNet used to run here, but on a 400×400 copy whose output was
            // stretched back to full size: blurry, blown-out photos (vivo,
            // 2026-11-08).
            val processed: Bitmap? = merged?.let { m ->
                val cleaned = stageOrNull("clean") { CleanPhoto.apply(m) }
                if (cleaned != null && cleaned !== m) m.recycle()
                cleaned ?: m
            }
            val photo = if (processed != null) {
                galleryRepository.saveProcessed(displayName, applyLook(processed, filter), exifSource = reference, jpegQuality = quality)
            } else {
                galleryRepository.saveWithLook(displayName, reference, filter, quality)
            }
            CaptureOutcome(photo)
        }
    }

    suspend operator fun invoke(frameCount: Int, filter: BaseFilter? = null): Result<CaptureOutcome> =
        runCatching { acquire(frameCount, filter).process() }

    private suspend fun merge(frames: List<ByteArray>): Bitmap {
        val first = decodeFrame(frames.first())
        val width = first.width
        val height = first.height
        val space = first.pixelSpace()
        val framePixels = mutableListOf(NightMerge.pixelsOf(first))
        val fit = nightFramesThatFit(frames.size, width * height * 4L, availableHeapBytes())
        if (fit < frames.size) Log.w(TAG, "night merge: heap fits $fit of ${frames.size} frames")
        check(fit >= 2) { "not enough heap for a second frame" }
        frames.subList(1, fit).forEach { jpeg -> framePixels += NightMerge.pixelsOf(decodeFrame(jpeg)) }
        return NightMerge.merge(framePixels, width, height, space)
    }

    private fun availableHeapBytes(): Long {
        val runtime = Runtime.getRuntime()
        return runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
    }
}
