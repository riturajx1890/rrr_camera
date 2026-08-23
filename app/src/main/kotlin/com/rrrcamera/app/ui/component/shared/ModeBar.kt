package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rrrcamera.app.core.constants.AppStrings
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraOnSurfaceMuted

private val MODES = listOf(
    CaptureMode.NIGHT to AppStrings.MODE_NIGHT,
    CaptureMode.PORTRAIT to AppStrings.MODE_PORTRAIT,
    CaptureMode.PHOTO to AppStrings.MODE_PHOTO,
    CaptureMode.VIDEO to AppStrings.MODE_VIDEO,
    CaptureMode.PRO to AppStrings.MODE_PRO
)

/** Only Photo is wired to a real capture pipeline through Step 09 — the rest are inert labels. */
@Composable
fun ModeBar(
    selectedMode: CaptureMode,
    onModeSelected: (CaptureMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        MODES.forEach { (mode, label) ->
            val isEnabled = mode == CaptureMode.PHOTO
            val isSelected = mode == selectedMode
            Text(
                text = label,
                color = when {
                    !isEnabled -> CameraOnSurfaceMuted.copy(alpha = 0.4f)
                    isSelected -> CameraAccent
                    else -> CameraOnSurfaceMuted
                },
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier
                    .clickable(enabled = isEnabled) { onModeSelected(mode) }
                    .padding(8.dp)
            )
        }
    }
}
