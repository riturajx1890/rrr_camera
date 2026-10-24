package com.rrrcamera.app.domain.usecase

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.rrrcamera.app.camera.FilterRenderer
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.profiles.BaseFilter
import com.rrrcamera.app.profiles.main.MainProfile
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private const val TAG = "CaptureStages"

/**
 * Shared rules for every capture use case (design doc 03 §3.3–3.4):
 * a shot is written pending, processed, then published — or deleted on any
 * failure — so nothing incomplete is ever visible in the gallery.
 */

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
internal suspend fun <T> stageOrNull(name: String, block: suspend () -> T): T? =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w(TAG, "$name failed, skipped: $e")
        null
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
