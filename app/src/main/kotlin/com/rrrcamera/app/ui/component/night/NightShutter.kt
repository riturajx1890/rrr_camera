package com.rrrcamera.app.ui.component.night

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
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraAccentDim
import com.rrrcamera.app.ui.theme.CameraShutterWhite

// Same visual as PhotoShutter/PortraitShutter — kept as its own composable
// since a night capture is a multi-second burst (several sequential
// exposures, not one instant shutter), so isCapturing staying true
// noticeably longer here is expected, real behavior.
private val OUTER_DIAMETER = 76.dp
private val INNER_INSET = 12.dp

@Composable
fun NightShutter(
    onCapture: () -> Unit,
    isCapturing: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(OUTER_DIAMETER)
            .clip(CircleShape)
            .border(width = 3.5.dp, color = if (isCapturing) CameraAccentDim else CameraAccent, shape = CircleShape)
            .clickable(enabled = !isCapturing, onClick = onCapture),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(OUTER_DIAMETER - INNER_INSET)
                .clip(CircleShape)
                .background(if (isCapturing) CameraShutterWhite.copy(alpha = 0.54f) else CameraShutterWhite)
        )
    }
}
