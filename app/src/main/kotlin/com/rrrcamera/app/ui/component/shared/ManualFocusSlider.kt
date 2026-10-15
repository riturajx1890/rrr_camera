package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterVintage
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp

private val SLIDER_HEIGHT = 250.dp
private val SLIDER_WIDTH = 30.dp
private val TRACK_MARGIN = 28.dp

// Real hardware LENS_FOCUS_DISTANCE range is device-specific (diopters, 0 =
// infinity up to a device-reported hyperfocal max) — CameraEngine doesn't
// currently surface the device's own max, so this uses the same fixed 0-10
// UI range the reference app does, matching CameraEngine.setFocusDistance's
// own diopter units directly.
private const val MAX_FOCUS_DISTANCE = 10f

/** Vertical drag manual-focus control — drag up = closer/macro, matching the reference app. Real hardware LENS_FOCUS_DISTANCE control (CameraEngine.setFocusDistance), not simulated blur. */
@Composable
fun ManualFocusSlider(
    distance: Float,
    onDistanceChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val latestDistance by rememberUpdatedState(distance)
    var dragAccumulatorPx by remember { mutableFloatStateOf(0f) }

    val trackHeightPx = with(LocalDensity.current) { (SLIDER_HEIGHT - TRACK_MARGIN * 2).toPx() }
    val progress = (distance / MAX_FOCUS_DISTANCE).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .height(SLIDER_HEIGHT)
            .width(SLIDER_WIDTH)
            .clip(RoundedCornerShape(15.dp))
            .background(Color.Black.copy(alpha = 0.5f))
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { dragAccumulatorPx = 0f },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        dragAccumulatorPx -= dragAmount
                        val newDistance = (latestDistance + dragAccumulatorPx / trackHeightPx * MAX_FOCUS_DISTANCE)
                            .coerceIn(0f, MAX_FOCUS_DISTANCE)
                        dragAccumulatorPx = 0f
                        if (newDistance.toInt() != latestDistance.toInt()) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        onDistanceChange(newDistance)
                    }
                )
            }
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .width(2.dp)
                .height(SLIDER_HEIGHT - TRACK_MARGIN * 2)
                .background(Color.White.copy(alpha = 0.3f))
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = TRACK_MARGIN)
                .width(2.dp)
                .height((SLIDER_HEIGHT - TRACK_MARGIN * 2) * progress)
                .background(Color(0xFFFFC107))
        )
        Icon(
            imageVector = Icons.Filled.FilterVintage,
            contentDescription = "Macro",
            tint = Color.White.copy(alpha = 0.7f),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp).height(12.dp)
        )
        Icon(
            imageVector = Icons.Filled.Landscape,
            contentDescription = "Infinity",
            tint = Color.White.copy(alpha = 0.7f),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).height(12.dp)
        )
    }
}
