package com.rrrcamera.app.ui.screen

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.ui.theme.CameraBackground
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraOnSurfaceMuted
import com.rrrcamera.app.ui.theme.CameraSurfaceVariant
import com.rrrcamera.app.viewmodel.GalleryViewModel
import java.util.concurrent.TimeUnit

/**
 * Coil-loaded thumbnails for photos (its default Android fetcher decodes a
 * content:// image URI directly, no extra setup needed). Video items show a
 * play-icon + duration placeholder instead of a decoded first-frame
 * thumbnail — an actual video-frame preview needs Coil's separate
 * coil-video decoder artifact, not pulled in for this step; tapping a video
 * still opens the real file via the system player (ACTION_VIEW), so
 * playback itself isn't affected, only the grid preview.
 *
 * Query is GalleryViewModel's bounded, most-recent-300 queryRecentMedia —
 * see GalleryRepository's own doc comment for why this isn't true
 * incremental Paging3 pagination.
 */
@Composable
fun GalleryScreen(
    galleryViewModel: GalleryViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val items by galleryViewModel.items.collectAsStateWithLifecycle()
    val isLoading by galleryViewModel.isLoading.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Without read access MediaStore only returns files this install created,
    // so after a reinstall (or for clips saved before one) the gallery looked
    // empty. Asked here, when the gallery is opened, not at launch. Either
    // answer reloads: a denial still lists what the app itself saved.
    val requestRead = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        galleryViewModel.refresh()
    }
    LaunchedEffect(Unit) {
        // The list used to load once at app start, so shots taken since were missing.
        galleryViewModel.refresh()
        val missing = mediaReadPermissions().filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) requestRead.launch(missing.toTypedArray())
    }

    Box(modifier = modifier.fillMaxSize().background(CameraBackground)) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = CameraOnSurface)
                }
                Text(
                    text = "Gallery",
                    color = CameraOnSurface,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }

            if (items.isEmpty() && !isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(text = "No photos or videos yet", color = CameraOnSurfaceMuted)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(2.dp)
                ) {
                    items(items = items, key = { it.uri.toString() }) { item ->
                        MediaGridTile(item = item, modifier = Modifier.padding(2.dp)) {
                            openInSystemViewer(context, item)
                        }
                    }
                }
            }
        }

        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        }
    }
}

private fun mediaReadPermissions(): List<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    } else {
        listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

private fun openInSystemViewer(context: android.content.Context, item: MediaItem) {
    val mimeType = context.contentResolver.getType(item.uri) ?: if (item is MediaItem.Video) "video/*" else "image/*"
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(item.uri, mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(intent) }
}

@Composable
private fun MediaGridTile(item: MediaItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .background(CameraSurfaceVariant)
            .clickable(onClick = onClick)
    ) {
        when (item) {
            is MediaItem.Photo -> AsyncImage(
                model = item.uri,
                contentDescription = item.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            is MediaItem.Video -> {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.align(Alignment.Center)
                )
                Text(
                    text = formatDuration(item.durationMillis),
                    color = Color.White,
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                )
            }
        }
    }
}

private fun formatDuration(durationMillis: Long): String {
    val totalSeconds = TimeUnit.MILLISECONDS.toSeconds(durationMillis)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
