package com.rrrcamera.app.ui.component.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.rrrcamera.app.ui.theme.CameraOnSurfaceMuted
import com.rrrcamera.app.ui.theme.CameraShutterWhite

private val OUTER_DIAMETER = 72.dp
private val INNER_INSET = 12.dp

@Composable
fun PhotoShutter(
    onCapture: () -> Unit,
    isCapturing: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(OUTER_DIAMETER)
            .clip(CircleShape)
            .border(width = 4.dp, color = CameraShutterWhite, shape = CircleShape)
            .clickable(enabled = !isCapturing, onClick = onCapture),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(OUTER_DIAMETER - INNER_INSET)
                .clip(CircleShape)
                .background(if (isCapturing) CameraOnSurfaceMuted else CameraShutterWhite)
        )
    }
}
