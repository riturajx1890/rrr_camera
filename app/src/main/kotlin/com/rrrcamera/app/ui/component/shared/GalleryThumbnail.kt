package com.rrrcamera.app.ui.component.shared

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraOnSurfaceMuted
import com.rrrcamera.app.ui.theme.CameraSurfaceVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "GalleryThumbnail"
private const val THUMBNAIL_SIZE_PX = 132

/** Circular last-capture thumbnail with a white ring border, matching the reference app — a rotating progress ring while [isProcessing] (the capture pipeline's still running its filter/HDR/merge pass), a plain gallery icon before any capture exists. */
@Composable
fun GalleryThumbnail(
    lastMediaUri: Uri?,
    isProcessing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val thumbnail by produceState<Bitmap?>(initialValue = null, key1 = lastMediaUri) {
        value = lastMediaUri?.let { uri ->
            withContext(Dispatchers.IO) {
                runCatching { loadThumbnail(context, uri) }
                    .onFailure { Log.e(TAG, "Failed to load thumbnail for $uri", it) }
                    .getOrNull()
            }
        }
    }

    Box(
        modifier = modifier.size(52.dp).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val bitmap = thumbnail
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(CameraSurfaceVariant)
                .then(
                    if (bitmap != null) {
                        Modifier
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Last capture",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(CircleShape)
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.PhotoLibrary,
                    contentDescription = "Gallery",
                    tint = CameraOnSurfaceMuted,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }
        if (bitmap != null) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(androidx.compose.ui.graphics.Color.Transparent)
            )
        }
        // Border ring, on top of the thumbnail image itself.
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
        )
        if (isProcessing) {
            CircularProgressIndicator(
                modifier = Modifier.size(50.dp),
                strokeWidth = 2.dp,
                color = CameraAccent
            )
        }
        androidx.compose.foundation.Canvas(modifier = Modifier.size(44.dp)) {
            drawCircle(
                color = CameraOnSurface.copy(alpha = if (bitmap != null) 0.9f else 0.25f),
                radius = size.minDimension / 2f,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx())
            )
        }
    }
}

// Deliberately does NOT use ContentResolver.loadThumbnail() (API 29+) — it
// reads through MediaProvider's own cached thumbnail, which isn't reliably
// invalidated by a DATE_MODIFIED touch on every OEM's provider. A photo
// that gets overwritten post-capture (filter applied, EXIF rewritten — see
// GalleryRepositoryImpl.overwritePhoto) could then show the stale
// pre-overwrite thumbnail indefinitely. Decoding straight from the file
// bytes on every call is slightly more work but always reflects what's
// actually on disk right now.
private fun loadThumbnail(context: Context, uri: Uri): Bitmap? {
    val mimeType = context.contentResolver.getType(uri).orEmpty()
    return if (mimeType.startsWith("video")) {
        decodeVideoFrame(context, uri)
    } else {
        decodeSampledBitmap(context, uri)
    }
}

private fun decodeVideoFrame(context: Context, uri: Uri): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        retriever.frameAtTime
    } finally {
        retriever.release()
    }
}

private fun decodeSampledBitmap(context: Context, uri: Uri): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }

    var sampleSize = 1
    while (bounds.outWidth / sampleSize > THUMBNAIL_SIZE_PX * 2) sampleSize *= 2

    val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded = context.contentResolver.openInputStream(uri)
        ?.use { BitmapFactory.decodeStream(it, null, decodeOptions) }
        ?: return null

    // BitmapFactory.decodeStream ignores the EXIF Orientation tag — same
    // reason the full photo needed it reapplied after FilterRenderer
    // (see GalleryRepositoryImpl.overwritePhoto). A real Gallery app reads
    // that tag itself, so the full photo displays upright there even
    // though the raw decoded pixels here are still sensor-orientation.
    val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
        ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } ?: ExifInterface.ORIENTATION_NORMAL
    val rotationDegrees = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    if (rotationDegrees == 0f) return decoded

    val matrix = Matrix().apply { postRotate(rotationDegrees) }
    return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
}
