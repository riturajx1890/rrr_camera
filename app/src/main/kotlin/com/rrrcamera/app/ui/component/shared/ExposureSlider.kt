package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraOnSurfaceMuted

private const val EXPOSURE_RANGE_STOPS = 6

/**
 * A fixed, round-number UI range (-6..+6) regardless of the actual device's
 * supported EV range — CameraEngine.setExposureCompensation clamps to
 * whatever the bound camera really supports, so this never needs to know it.
 */
@Composable
fun ExposureSlider(
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text = "Exposure", color = CameraOnSurfaceMuted)
            Text(
                text = if (value > 0) "+$value" else value.toString(),
                color = if (value == 0) CameraOnSurface else CameraAccent
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.toInt()) },
            valueRange = -EXPOSURE_RANGE_STOPS.toFloat()..EXPOSURE_RANGE_STOPS.toFloat(),
            steps = EXPOSURE_RANGE_STOPS * 2 - 1
        )
    }
}
