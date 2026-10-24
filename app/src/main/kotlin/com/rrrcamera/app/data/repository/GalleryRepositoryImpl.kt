package com.rrrcamera.app.data.repository

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.rrrcamera.app.camera.sampleSizeFor
import com.rrrcamera.app.data.datasource.ExifCopy
import com.rrrcamera.app.data.datasource.MediaPublisher
import com.rrrcamera.app.data.model.MediaItem
import java.io.ByteArrayInputStream
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class GalleryRepositoryImpl(private val context: Context) : GalleryRepository {

    // Same folder the stock camera app saves to (DCIM/Camera, the standard
    // Android convention basically every OEM's own camera app uses) rather
    // than a separate "Pictures/RRR Camera" subfolder — the "RRR_" filename
    // prefix is what distinguishes this app's own shots, not a dedicated
    // folder. See MediaPublisher for how each API level keeps an incomplete
    // photo out of the gallery.
    override suspend fun createPendingPhoto(displayName: String, bitmap: Bitmap, jpegQuality: Int, exifSource: ByteArray?): Uri {
        val uri = writePendingPhoto(displayName) { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, stream)) { "JPEG encode failed" }
        }
        // The pixels were already turned upright, so the camera's tags are
        // kept but orientation is "normal".
        if (exifSource != null) {
            val tags = ExifCopy.read(ExifInterface(ByteArrayInputStream(exifSource)))
            withContext(Dispatchers.IO) { writeExif(uri, tags, ExifInterface.ORIENTATION_NORMAL) }
        }
        return uri
    }

    private fun writeExif(uri: Uri, tags: Map<String, String>, orientation: Int) {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            ExifCopy.write(ExifInterface(requireNotNull(uri.path)), tags, orientation)
            return
        }
        context.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
            ExifCopy.write(ExifInterface(pfd.fileDescriptor), tags, orientation)
        }
    }

    // The camera's own bytes, untouched: no decode/re-encode generation loss,
    // and the HAL's EXIF (exposure, ISO, lens, orientation tag) and colour
    // profile survive. Plain photos used to lose all of it (image-quality
    // plan Q2.1, design doc 03 §3.2.4).
    override suspend fun createPendingPhotoFromJpeg(displayName: String, jpeg: ByteArray): Uri =
        writePendingPhoto(displayName) { stream -> stream.write(jpeg) }

    private suspend fun writePendingPhoto(displayName: String, write: (OutputStream) -> Unit): Uri = withContext(Dispatchers.IO) {
        if (!MediaPublisher.isScopedStorage) {
            val file = File(MediaPublisher.pendingDir(context), "$displayName.jpg")
            try {
                file.outputStream().use(write)
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
            return@withContext Uri.fromFile(file)
        }

        val contentValues = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, MediaPublisher.RELATIVE_DIR)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
            ?: error("MediaStore insert returned null")
        try {
            context.contentResolver.openOutputStream(uri)?.use(write) ?: error("Could not open output stream for $uri")
        } catch (e: Throwable) {
            runCatching { context.contentResolver.delete(uri, null, null) }
            throw e
        }
        uri
    }

    override suspend fun publishPhoto(pending: Uri): Uri = withContext(Dispatchers.IO) {
        if (pending.scheme == ContentResolver.SCHEME_FILE) {
            val file = File(requireNotNull(pending.path))
            return@withContext MediaPublisher.publishLegacy(
                context, file, file.nameWithoutExtension, "image/jpeg", MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            )
        }
        val values = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        context.contentResolver.update(pending, values, null, null)
        pending
    }

    override suspend fun readPhoto(uri: Uri): MediaItem.Photo = withContext(Dispatchers.IO) {
        val projection = arrayOf(
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT
        )
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME))
                val dateTaken = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN))
                val width = cursor.getInt(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH))
                val height = cursor.getInt(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT))
                return@withContext MediaItem.Photo(uri, name, dateTaken, width, height)
            }
        }
        MediaItem.Photo(uri, uri.lastPathSegment.orEmpty(), System.currentTimeMillis(), 0, 0)
    }

    override suspend fun readVideo(uri: Uri): MediaItem.Video = withContext(Dispatchers.IO) {
        val projection = arrayOf(
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATE_TAKEN,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DURATION
        )
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME))
                val dateTaken = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_TAKEN))
                val width = cursor.getInt(cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH))
                val height = cursor.getInt(cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT))
                val duration = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION))
                return@withContext MediaItem.Video(uri, name, dateTaken, width, height, duration)
            }
        }
        MediaItem.Video(uri, uri.lastPathSegment.orEmpty(), System.currentTimeMillis(), 0, 0, 0)
    }

    override suspend fun readPhotoBitmap(uri: Uri, minShortSide: Int): Bitmap = withContext(Dispatchers.IO) {
        val options = BitmapFactory.Options()
        if (minShortSide > 0) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            options.inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, minShortSide)
        }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        } ?: error("Could not decode photo at $uri")
    }

    // BitmapFactory.decodeStream above returns pixels in the sensor's native
    // (unrotated) orientation and ignores the EXIF Orientation tag — the tag
    // is what actually makes a device-mounted-landscape sensor's output show
    // upright. FilterRenderer only recolors pixels, it never rotates them,
    // so the original tag still correctly describes how to display the
    // filtered result too. Read it here, before overwritePhoto truncates the
    // file and the original tag is lost with it.
    override suspend fun readExifOrientation(uri: Uri): Int = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL
    }

    // "wt" = write + truncate — without truncating, some providers append
    // instead of replacing the original CameraX-saved JPEG bytes.
    // Bitmap.compress writes no EXIF data at all, so the file's tags are
    // read before the overwrite and written back after it, with
    // [exifOrientation] — otherwise every processed photo lost the camera's
    // EXIF and saved rotated wrong.
    override suspend fun overwritePhoto(uri: Uri, bitmap: Bitmap, exifOrientation: Int, jpegQuality: Int): Unit = withContext(Dispatchers.IO) {
        val tags = context.contentResolver.openInputStream(uri)?.use { ExifCopy.read(ExifInterface(it)) }.orEmpty()
        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: error("Could not open output stream for $uri")
        stream.use { bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, it) }
        writeExif(uri, tags, exifOrientation)
        // Both writes above go through a raw stream/file descriptor rather
        // than a ContentResolver update, so MediaStore never learns the file
        // changed — it keeps serving whatever thumbnail/metadata it cached
        // right after CameraX's original (unfiltered) save. Touching
        // DATE_MODIFIED forces MediaStore to invalidate that cache, which is
        // what GalleryThumbnail.kt's loadThumbnail() (and the system Gallery
        // app) actually read. A pending API 24–28 file has no row yet.
        if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            val touch = ContentValues().apply {
                put(MediaStore.MediaColumns.DATE_MODIFIED, System.currentTimeMillis() / 1000)
            }
            context.contentResolver.update(uri, touch, null, null)
        }
        Unit
    }

    // Used to discard intermediate frames (HDR brackets, the rest of a Night
    // burst, AutoHDR's trial shot) and any pending photo whose job failed.
    override suspend fun deletePhoto(uri: Uri): Unit = withContext(Dispatchers.IO) {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            File(requireNotNull(uri.path)).delete()
        } else {
            context.contentResolver.delete(uri, null, null)
        }
        Unit
    }

    // MediaStore.Files (not two separate Images/Video queries) so photo and
    // video rows can be sorted together in one pass. Photos/videos now land
    // in the SAME folder the stock camera app uses (DCIM/Camera — see
    // writeNewPhoto / VideoRecorder), not a dedicated RRR-only subfolder, so
    // filtering by RELATIVE_PATH would show every stock-app photo too.
    // Filtered by the "RRR_" filename prefix instead — the same marker that
    // distinguishes this app's own shots for the user.
    //
    // Sorted by DATE_ADDED, not DATE_TAKEN — DATE_TAKEN isn't reliably
    // populated for every video row across OEM MediaStore implementations,
    // DATE_ADDED is. DATE_TAKEN is still preferred per-item when present
    // (falls back to DATE_ADDED*1000 otherwise) since it's the more accurate
    // "when was this actually captured" value MediaItem exposes elsewhere.
    override suspend fun queryRecentMedia(limit: Int): List<MediaItem> = withContext(Dispatchers.IO) {
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.DATE_TAKEN,
            MediaStore.Files.FileColumns.DATE_ADDED,
            MediaStore.Files.FileColumns.WIDTH,
            MediaStore.Files.FileColumns.HEIGHT,
            MediaStore.Files.FileColumns.DURATION
        )
        val selection = "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ? " +
            "AND ${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        val selectionArgs = arrayOf(
            // SQL LIKE's "_" wildcard matches any single character, so this
            // also matches a theoretical "RRRXfoo.jpg" — a real but harmless
            // over-match (nothing else plausibly names files that way);
            // not worth an ESCAPE clause for.
            "RRR_%",
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )
        // Appending LIMIT onto the sortOrder clause is a well-established,
        // long-working technique against MediaStore's provider (which passes
        // this string mostly verbatim into the underlying SQL query) — no
        // Bundle-based QUERY_ARG_LIMIT here since that's API 30+ only and
        // this app's minSdk is 24.
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_ADDED} DESC LIMIT $limit"

        val items = mutableListOf<MediaItem>()
        context.contentResolver.query(collection, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val typeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val dateTakenCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_TAKEN)
            val dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
            val widthCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.WIDTH)
            val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.HEIGHT)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DURATION)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val name = cursor.getString(nameCol).orEmpty()
                val dateTaken = cursor.getLong(dateTakenCol).takeIf { it > 0 } ?: (cursor.getLong(dateAddedCol) * 1000)
                val width = cursor.getInt(widthCol)
                val height = cursor.getInt(heightCol)

                when (cursor.getInt(typeCol)) {
                    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> {
                        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                        items += MediaItem.Photo(uri, name, dateTaken, width, height)
                    }
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> {
                        val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                        items += MediaItem.Video(uri, name, dateTaken, width, height, cursor.getLong(durationCol))
                    }
                }
            }
        }
        items
    }
}
