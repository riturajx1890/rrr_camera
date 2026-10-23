package com.rrrcamera.app.ui.component.portrait

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.rrrcamera.app.ui.theme.CameraOnSurfaceMuted
import com.rrrcamera.app.ui.theme.CameraRadius
import com.rrrcamera.app.ui.theme.CameraSize
import com.rrrcamera.app.ui.theme.CameraSurfaceVariant
import com.rrrcamera.app.ui.theme.CameraText

/**
 * Debug-only depth-map preview of the last captured portrait. Not a live
 * overlay — MiDaS is too expensive to run on every viewfinder frame (see
 * DepthEstimator's own docs on that tradeoff), so this always shows the
 * *previous* capture's depth map. Grayscale, brighter = nearer the camera
 * (MiDaS's own inverse-depth convention, unchanged here) — this is the
 * actual signal CapturePortraitUseCase's blur pass used to decide blur
 * radius per pixel, made visible so Step 27/28's "graduated by distance,
 * not a flat cutout" goal can be checked on-device instead of just trusted.
 */
@Composable
fun PortraitDepthOverlay(
    depthPreview: Bitmap?,
    modifier: Modifier = Modifier
) {
    if (depthPreview == null) return
    Column(modifier = modifier) {
        Text(text = "Depth (last capture)", color = CameraOnSurfaceMuted, style = CameraText.badge)
        Image(
            bitmap = depthPreview.asImageBitmap(),
            contentDescription = "Depth map of the last portrait capture",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(CameraSize.focusRing)
                .clip(RoundedCornerShape(CameraRadius.md))
                .background(CameraSurfaceVariant)
                .border(CameraSize.hairline, CameraSurfaceVariant, RoundedCornerShape(CameraRadius.md))
        )
    }
}
