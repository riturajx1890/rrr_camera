package com.rrrcamera.app.data.repository

import android.graphics.Bitmap
import android.net.Uri
import com.rrrcamera.app.data.model.MediaItem

interface GalleryRepository {
    /** Inserts a new MediaStore image entry and writes [bitmap] into it at [jpegQuality] — the raw-Camera2 engine hands back a decoded Bitmap, not a CameraX-managed Uri, so the repository layer owns the MediaStore write itself now. */
    suspend fun writeNewPhoto(displayName: String, bitmap: Bitmap, jpegQuality: Int): Uri
    suspend fun readPhoto(uri: Uri): MediaItem.Photo
    suspend fun readVideo(uri: Uri): MediaItem.Video
    suspend fun readPhotoBitmap(uri: Uri): Bitmap
    suspend fun readExifOrientation(uri: Uri): Int
    suspend fun overwritePhoto(uri: Uri, bitmap: Bitmap, exifOrientation: Int, jpegQuality: Int)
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
