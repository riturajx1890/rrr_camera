package com.rrrcamera.app.data.datasource

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import java.io.File

private const val TAG = "MediaPublisher"

/**
 * The one place that decides how a finished photo or video becomes visible
 * in the gallery (design doc 03 §3.4, §3.6). Rule on every API level: an
 * incomplete file is never visible as finished media.
 *
 * - API 29+: MediaStore rows inserted with IS_PENDING = 1 and flipped to 0
 *   once complete (done by the callers, which own the row).
 * - API 24–28 has no IS_PENDING. Files are produced in app-private cache
 *   ([pendingDir]) and only moved into DCIM/Camera once complete: copied
 *   under a hidden ".tmp" name, renamed (atomic on the same volume), then
 *   registered with MediaStore. Needs WRITE_EXTERNAL_STORAGE (requested by
 *   MainActivity on these versions).
 */
object MediaPublisher {

    const val RELATIVE_DIR = "DCIM/Camera"
    private const val PENDING_PHOTOS = "pending_photos"
    const val PENDING_VIDEOS = "video_captures"

    val isScopedStorage: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    fun pendingDir(context: Context, name: String = PENDING_PHOTOS): File =
        File(context.cacheDir, name).apply { mkdirs() }

    /** API 24–28: moves the finished [source] into DCIM/Camera and inserts its MediaStore row. [source] is deleted on success. */
    @Suppress("DEPRECATION")
    fun publishLegacy(context: Context, source: File, displayName: String, mimeType: String, collection: Uri): Uri {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "Camera").apply { mkdirs() }
        val extension = source.extension
        var target = File(dir, "$displayName.$extension")
        var n = 1
        while (target.exists()) target = File(dir, "${displayName}_${n++}.$extension")

        val tmp = File(dir, ".${target.name}.tmp")
        try {
            source.copyTo(tmp, overwrite = true)
            check(tmp.renameTo(target)) { "rename to ${target.name} failed" }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DATA, target.absolutePath)
            put(MediaStore.MediaColumns.DISPLAY_NAME, target.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.DATE_ADDED, System.currentTimeMillis() / 1000)
        }
        val uri = try {
            context.contentResolver.insert(collection, values) ?: error("MediaStore insert returned null")
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        source.delete()
        // Fills in width/height/duration, which a plain insert doesn't.
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mimeType), null)
        return uri
    }

    /**
     * Deletes what a previous process left behind: our own pending MediaStore
     * rows (API 29+), cache files that were never published, and half-copied
     * ".tmp" files (API 24–28). Only touches items older than
     * [olderThanMillis] (the process start), so it can't race a capture that
     * starts while it runs.
     */
    fun sweepIncomplete(context: Context, olderThanMillis: Long) {
        runCatching {
            for (name in listOf(PENDING_PHOTOS, PENDING_VIDEOS)) {
                File(context.cacheDir, name).listFiles()
                    ?.filter { it.lastModified() < olderThanMillis }
                    ?.forEach { it.delete() }
            }
        }.onFailure { Log.w(TAG, "cache sweep failed: ${it.message}") }

        if (isScopedStorage) {
            for (collection in listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)) {
                runCatching { deleteOwnPendingRows(context, collection, olderThanMillis / 1000) }
                    .onFailure { Log.w(TAG, "pending-row sweep failed for $collection: ${it.message}") }
            }
        } else {
            runCatching {
                @Suppress("DEPRECATION")
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "Camera")
                    .listFiles { f -> f.name.startsWith(".RRR_") && f.name.endsWith(".tmp") && f.lastModified() < olderThanMillis }
                    ?.forEach { it.delete() }
            }.onFailure { Log.w(TAG, "tmp sweep failed: ${it.message}") }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun deleteOwnPendingRows(context: Context, collection: Uri, olderThanSeconds: Long) {
        val selection = "${MediaStore.MediaColumns.IS_PENDING} = 1 AND " +
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE 'RRR_%' AND " +
            "${MediaStore.MediaColumns.DATE_ADDED} < ?"
        val args = arrayOf(olderThanSeconds.toString())
        val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val query = Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY)
            }
            context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), query, null)
        } else {
            @Suppress("DEPRECATION")
            context.contentResolver.query(MediaStore.setIncludePending(collection), arrayOf(MediaStore.MediaColumns._ID), selection, args, null)
        }
        val ids = mutableListOf<Long>()
        cursor?.use { while (it.moveToNext()) ids += it.getLong(0) }
        for (id in ids) {
            val item = android.content.ContentUris.withAppendedId(collection, id)
            @Suppress("DEPRECATION")
            val target = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) item else MediaStore.setIncludePending(item)
            context.contentResolver.delete(target, null, null)
        }
        if (ids.isNotEmpty()) Log.i(TAG, "swept ${ids.size} pending row(s) from $collection")
    }
}
