package com.rrrcamera.app.data.repository

import android.graphics.Bitmap
import android.net.Uri
import com.rrrcamera.app.data.model.MediaItem

interface GalleryRepository {
    /**
     * Writes [bitmap] as a new photo that is NOT visible in any gallery yet —
     * a pending MediaStore row on API 29+, an app-private file on API 24–28.
     * Every pending photo must end in [publishPhoto] or [deletePhoto]; the
     * startup sweep removes any a dead process left behind. Readable,
     * overwritable and deletable by this app like a published one.
     */
    suspend fun createPendingPhoto(displayName: String, bitmap: Bitmap, jpegQuality: Int, exifSource: ByteArray? = null): Uri

    /** Same, from the camera's JPEG bytes written as they are (no re-encode). */
    suspend fun createPendingPhotoFromJpeg(displayName: String, jpeg: ByteArray): Uri

    /** Makes a pending photo visible. Returns its final Uri, which differs from [pending] on API 24–28. */
    suspend fun publishPhoto(pending: Uri): Uri

    suspend fun readPhoto(uri: Uri): MediaItem.Photo
    suspend fun readVideo(uri: Uri): MediaItem.Video

    /** Decodes the photo. With [minShortSide] > 0, decodes at the largest power-of-two reduction that keeps the short side ≥ [minShortSide] — for proxies, which don't need 16 MP. */
    suspend fun readPhotoBitmap(uri: Uri, minShortSide: Int = 0): Bitmap
    suspend fun readExifOrientation(uri: Uri): Int
    suspend fun overwritePhoto(uri: Uri, bitmap: Bitmap, exifOrientation: Int, jpegQuality: Int)

    /** Deletes a published or pending photo. Safe to call twice. */
    suspend fun deletePhoto(uri: Uri)

    /**
     * A bounded, most-recent-first query (default 300) across both photo and
     * video buckets this app writes to — NOT true incremental/cursor paging
     * (no Paging3 integration, no page tokens). For a personal camera app's
     * own gallery that's a reasonable, honestly-scoped tradeoff rather than
     * building a much larger paging pipeline for a collection that's
     * realistically never going to be social-feed-scale.
     */
    suspend fun queryRecentMedia(limit: Int = 300): List<MediaItem>
}
