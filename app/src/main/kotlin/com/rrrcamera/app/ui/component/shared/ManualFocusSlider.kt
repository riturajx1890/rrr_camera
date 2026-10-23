package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterVintage
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraSpacing

// Real hardware LENS_FOCUS_DISTANCE range is device-specific (diopters, 0 =
// infinity up to a device-reported hyperfocal max) — CameraEngine doesn't
// currently surface the device's own max, so this uses the same fixed 0-10
// UI range the reference app does, matching CameraEngine.setFocusDistance's
// own diopter units directly.
private const val MAX_FOCUS_DISTANCE = 10f

/** Vertical drag manual-focus control — drag up = closer/macro, matching the reference app. Real hardware LENS_FOCUS_DISTANCE control (CameraEngine.setFocusDistance), not simulated blur. Continuous; drawing is VerticalDragSlider's. */
@Composable
fun ManualFocusSlider(
    distance: Float,
    onDistanceChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val latestDistance by rememberUpdatedState(distance)

    VerticalDragSlider(
        progress = distance / MAX_FOCUS_DISTANCE,
        accentColor = CameraAccent,
        onDrag = { fraction ->
            val newDistance = (latestDistance + fraction * MAX_FOCUS_DISTANCE).coerceIn(0f, MAX_FOCUS_DISTANCE)
            if (newDistance.toInt() != latestDistance.toInt()) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            onDistanceChange(newDistance)
        },
        modifier = modifier,
        topLabel = {
            Icon(
                imageVector = Icons.Filled.FilterVintage,
                contentDescription = "Macro",
                tint = Color.White.copy(alpha = CameraAlpha.scrimStrong),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = CameraSpacing.sm).height(CameraSpacing.md)
            )
        },
        bottomLabel = {
            Icon(
                imageVector = Icons.Filled.Landscape,
                contentDescription = "Infinity",
                tint = Color.White.copy(alpha = CameraAlpha.scrimStrong),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = CameraSpacing.sm).height(CameraSpacing.md)
            )
        }
    )
}
