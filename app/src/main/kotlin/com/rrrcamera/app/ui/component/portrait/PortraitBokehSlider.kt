package com.rrrcamera.app.ui.component.portrait

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraOnSurfaceMuted
import com.rrrcamera.app.ui.theme.CameraSpacing
import kotlin.math.roundToInt

// Standard photographic full-stop aperture sequence — real values, not
// arbitrary round numbers. There's no actual lens behind this control:
// CapturePortraitUseCase's "bokeh intensity" is a software blur-amount
// multiplier (see computeBlurAmount / blurBackground), not a real
// aperture. f-stop labels are just the familiar photographic framing every
// phone's portrait mode uses for this same kind of control.
private val F_STOPS = listOf(1.4f, 2f, 2.8f, 4f, 5.6f, 8f, 11f, 16f)
private val LAST_INDEX = F_STOPS.size - 1

/** Wide aperture (low f-number, left) = strong blur; narrow (f/16, right) = minimal blur. */
@Composable
fun PortraitBokehSlider(
    intensity: Float,
    onIntensityChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    // Slider position 0 = f/1.4 (intensity 1.0) ... LAST_INDEX = f/16 (intensity 0.0).
    val position = ((1f - intensity) * LAST_INDEX).roundToInt().coerceIn(0, LAST_INDEX)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(CameraSpacing.sm)) {
            Text(text = "Bokeh", color = CameraOnSurfaceMuted)
            Text(text = "f/${formatFStop(F_STOPS[position])}", color = CameraAccent)
        }
        Slider(
            value = position.toFloat(),
            onValueChange = { raw ->
                val newPosition = raw.roundToInt().coerceIn(0, LAST_INDEX)
                onIntensityChange(1f - newPosition.toFloat() / LAST_INDEX)
            },
            valueRange = 0f..LAST_INDEX.toFloat(),
            steps = LAST_INDEX - 1
        )
    }
}

private fun formatFStop(value: Float): String =
    if (value == value.toInt().toFloat()) value.toInt().toString() else value.toString()
