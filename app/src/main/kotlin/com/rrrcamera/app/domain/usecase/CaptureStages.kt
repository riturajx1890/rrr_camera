package com.rrrcamera.app.domain.usecase

import com.rrrcamera.app.domain.capture.CaptureTrace
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.rrrcamera.app.camera.FilterRenderer
import com.rrrcamera.app.camera.decodeUprightJpeg
import com.rrrcamera.app.camera.sampleSizeFor
import com.rrrcamera.app.domain.capture.Taken
import kotlinx.coroutines.Dispatchers
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.profiles.BaseFilter
import com.rrrcamera.app.profiles.main.MainProfile
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private const val TAG = "CaptureStages"

/**
 * Shared rules for every capture use case (design doc 03 §3.1–3.4): a shot
 * is taken as JPEG bytes, processed, saved pending once, then published — or
 * deleted on any failure — so nothing incomplete is ever visible in the
 * gallery, and no burst frame is ever written there at all.
 */

/** What a finished shot produced. [depthPreview] is Portrait's debug depth map, when it ran. */
data class CaptureOutcome(val photo: MediaItem.Photo, val depthPreview: Bitmap? = null)

/**
 * A shot whose frames are taken — held as the HAL's JPEG bytes, nothing
 * saved yet — but not processed (design doc 03 §3.1). The camera is free as
 * soon as one exists; [process] decodes, runs the mode's stages, saves once
 * and publishes, off the camera.
 */
typealias PendingShot = Taken<CaptureOutcome>

private const val MB = 1024L * 1024L

/** Java heap that can still be allocated (pixel arrays live there; decoded bitmaps don't, on API 26+). */
internal fun freeHeapBytes(): Long {
    val runtime = Runtime.getRuntime()
    return runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
}

/** Pixel count of a JPEG, from its header only. */
internal fun jpegPixels(jpeg: ByteArray): Long {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    return bounds.outWidth.toLong() * bounds.outHeight
}

// Java-heap working sets per pixel, measured from the code: CleanPhoto holds
// the input and output ARGB arrays (8 B/px; its strips are small); HDR
// fusion holds 3 frame arrays, the output and 3 luma bytes (19 B/px).
internal const val CLEAN_BYTES_PER_PIXEL = 8L
internal const val HDR_FUSE_BYTES_PER_PIXEL = 19L

/** Bytes of the HAL JPEGs [frames] hold while they wait to be processed. */
internal fun heldBytes(frames: List<ByteArray>): Long = frames.sumOf { it.size.toLong() }

/** The HAL JPEG as an upright bitmap, decoded on Default — never on the camera thread (doc 03 P6). */
internal suspend fun decodeFrame(jpeg: ByteArray): Bitmap = withContext(Dispatchers.Default) {
    decodeUprightJpeg(jpeg) ?: error("Could not decode captured JPEG")
}

/** A small decode of [jpeg] for heuristics: inSampleSize, never the full frame (doc 03 P9). Not rotated. */
internal suspend fun decodeFrameProxy(jpeg: ByteArray, minShortSide: Int): Bitmap = withContext(Dispatchers.Default) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, minShortSide) }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) ?: error("Could not decode captured JPEG")
}

/**
 * Saves [photo] as a pending photo (one JPEG encode) with the camera EXIF of
 * [exifSource] copied over, publishes it and reads it back. [photo] is recycled.
 */
internal suspend fun GalleryRepository.saveProcessed(displayName: String, photo: Bitmap, exifSource: ByteArray, jpegQuality: Int): MediaItem.Photo {
    val start = System.nanoTime()
    val pending = try {
        createPendingPhoto(displayName, photo, jpegQuality, exifSource = exifSource)
    } finally {
        photo.recycle()
    }
    Log.i(TAG, "encode + write: ${(System.nanoTime() - start) / 1_000_000} ms")
    return publishOrDiscard(pending)
}

/** Saves the HAL's JPEG exactly as it is — no decode, no re-encode — and publishes it. */
internal suspend fun GalleryRepository.saveUnprocessed(displayName: String, jpeg: ByteArray): MediaItem.Photo =
    publishOrDiscard(createPendingPhotoFromJpeg(displayName, jpeg))

/** [jpeg] with the chosen look, or saved exactly as the camera made it when there's none (or it can't be decoded). */
internal suspend fun GalleryRepository.saveWithLook(displayName: String, jpeg: ByteArray, filter: BaseFilter?, jpegQuality: Int): MediaItem.Photo =
    saveDeveloped(displayName, jpeg, jpegQuality, develop = if (filter.isLook()) { photo -> applyLook(photo, filter) } else null)

/**
 * The one save of every shot (design doc 03 §3.2.4, §3.4): [develop] runs
 * on the decoded upright frame, then one encode with [jpeg]'s camera EXIF.
 * With no [develop], or when the frame can't even be decoded (out of
 * memory), the camera's JPEG is saved as it is — the user always gets a
 * photo, and a passthrough keeps the HAL's EXIF and orientation untouched.
 */
internal suspend fun GalleryRepository.saveDeveloped(
    displayName: String,
    jpeg: ByteArray,
    jpegQuality: Int,
    develop: (suspend (Bitmap) -> Bitmap)?
): MediaItem.Photo {
    if (develop == null) return saveUnprocessed(displayName, jpeg)
    val decoded = stageOrNull("decode") { decodeFrame(jpeg) } ?: return saveUnprocessed(displayName, jpeg)
    return saveProcessed(displayName, develop(decoded), exifSource = jpeg, jpegQuality = jpegQuality)
}

/** Publishes [pending] and reads it back. If publishing fails, the pending photo is deleted. */
internal suspend fun GalleryRepository.publishOrDiscard(pending: Uri): MediaItem.Photo {
    val published = try {
        publishPhoto(pending)
    } catch (e: Throwable) {
        discard(pending)
        throw e
    }
    return readPhoto(published)
}

/** Deletes [uri] even if the caller is being cancelled; never throws. */
internal suspend fun GalleryRepository.discard(uri: Uri) {
    withContext(NonCancellable) {
        runCatching { deletePhoto(uri) }.onFailure { Log.w(TAG, "could not delete $uri: ${it.message}") }
    }
}

/**
 * Runs one processing stage. If it fails (an OutOfMemoryError included),
 * the stage is dropped and null returned, so the caller keeps the stage's
 * input — the user always gets a photo. Cancellation is never swallowed.
 */
internal suspend fun <T> stageOrNull(name: String, needsBytes: Long = 0L, block: suspend () -> T): T? {
    // Doc 03 §3.3: a stage that can't fit is skipped up front, not run into
    // an OutOfMemoryError (which can hit any thread, not just this one).
    val free = freeHeapBytes()
    if (needsBytes > free) {
        Log.w(TAG, "$name skipped: needs ${needsBytes / MB} MB, ${free / MB} MB free")
        return null
    }
    return try {
        val start = System.nanoTime()
        CaptureTrace.section("stage:$name") { block() }.also { Log.i(TAG, "$name: ${(System.nanoTime() - start) / 1_000_000} ms") }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w(TAG, "$name failed, skipped: $e")
        null
    }
}

/** True when [this] filter changes pixels. Main is the camera's own rendering (owner decision 2026-10-24). */
internal fun BaseFilter?.isLook(): Boolean = this != null && id != MainProfile.id

/**
 * Applies the chosen filter as the last stage of every mode — Photo, HDR,
 * Night, Portrait — so the look the user picked is the look they get.
 * Returns the bitmap to save: [photo] itself when there's no look or the
 * filter fails (the stage fallback rule), otherwise a new bitmap, and
 * [photo] is recycled.
 */
internal suspend fun applyLook(photo: Bitmap, filter: BaseFilter?): Bitmap {
    if (!filter.isLook()) return photo
    val look = filter!!
    val filtered = stageOrNull("filter ${look.id}") { FilterRenderer.render(photo, look.profile) } ?: return photo
    if (filtered !== photo) photo.recycle()
    return filtered
}
