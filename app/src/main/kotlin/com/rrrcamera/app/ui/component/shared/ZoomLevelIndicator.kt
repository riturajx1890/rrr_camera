package com.rrrcamera.app.ui.component.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrrcamera.app.ui.theme.CameraAccent
import kotlinx.coroutines.delay

/**
 * Momentary "1.5x" readout that appears whenever [zoomRatio] changes and
 * fades out after ~1.2s, matching the reference camera app's pinch-zoom
 * feedback. Suppressed on the very first composition so it doesn't flash
 * the moment a screen/mode opens at the default zoom.
 */
@Composable
fun ZoomLevelIndicator(zoomRatio: Float, modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    var isFirst by remember { mutableStateOf(true) }

    LaunchedEffect(zoomRatio) {
        if (isFirst) {
            isFirst = false
        } else {
            visible = true
            delay(1200)
            visible = false
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(200)),
        modifier = modifier
    ) {
        val label = if (zoomRatio == zoomRatio.toInt().toFloat()) {
            "${zoomRatio.toInt()}x"
        } else {
            "%.1fx".format(zoomRatio)
        }
        Text(
            text = label,
            color = CameraAccent,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(Color.Black.copy(alpha = 0.75f))
                .border(1.5.dp, CameraAccent, RoundedCornerShape(20.dp))
                .padding(horizontal = 16.dp, vertical = 8.dp)
        )
    }
}
