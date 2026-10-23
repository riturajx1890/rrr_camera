package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraSpacing
import com.rrrcamera.app.ui.theme.CameraText
import kotlin.math.roundToInt

/**
 * Vertical drag exposure control — replaces the old always-visible
 * horizontal slider with a collapsible viewfinder overlay (sun-icon toggle
 * + this), matching the reference app's layout. Drag up = brighter,
 * matching a real camera's exposure dial convention. Moves in whole
 * exposure-compensation steps; drawing is VerticalDragSlider's.
 */
@Composable
fun VerticalExposureSlider(
    value: Int,
    min: Int,
    max: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    labelMin: String = "$min",
    labelMax: String = "+$max"
) {
    if (min >= max) return
    val haptic = LocalHapticFeedback.current
    val latestValue by rememberUpdatedState(value)
    var dragAccumulator by remember { mutableFloatStateOf(0f) }

    VerticalDragSlider(
        progress = (value - min).toFloat() / (max - min),
        accentColor = CameraAccent,
        onDragStart = { dragAccumulator = 0f },
        onDrag = { fraction ->
            dragAccumulator += fraction
            val newValue = (latestValue + (dragAccumulator * (max - min)).roundToInt()).coerceIn(min, max)
            if (newValue != latestValue) {
                dragAccumulator = 0f
                onValueChange(newValue)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        },
        modifier = modifier,
        topLabel = {
            Text(text = labelMax, color = Color.White.copy(alpha = CameraAlpha.scrimStrong), style = CameraText.badge, modifier = Modifier.align(Alignment.TopCenter).padding(top = CameraSpacing.sm))
        },
        bottomLabel = {
            Text(text = labelMin, color = Color.White.copy(alpha = CameraAlpha.scrimStrong), style = CameraText.badge, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = CameraSpacing.sm))
        }
    )
}
