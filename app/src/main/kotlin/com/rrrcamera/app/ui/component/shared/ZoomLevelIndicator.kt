package com.rrrcamera.app.ui.component.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraMotion
import com.rrrcamera.app.ui.theme.CameraRadius
import com.rrrcamera.app.ui.theme.CameraSpacing
import com.rrrcamera.app.ui.theme.CameraText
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
        enter = fadeIn(tween(CameraMotion.STANDARD_MS)),
        exit = fadeOut(tween(CameraMotion.STANDARD_MS)),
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
            style = CameraText.display,
            modifier = Modifier
                .clip(RoundedCornerShape(CameraRadius.pill))
                .background(Color.Black.copy(alpha = CameraAlpha.scrimStrong))
                .padding(horizontal = CameraSpacing.lg, vertical = CameraSpacing.sm)
        )
    }
}
