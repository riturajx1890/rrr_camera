package com.rrrcamera.app.ui.component.photo

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.rrrcamera.app.data.model.HdrMode
import com.rrrcamera.app.ui.component.shared.CameraControlBox
import com.rrrcamera.app.ui.component.shared.cameraControlTint
import com.rrrcamera.app.ui.theme.CameraText

/**
 * Plain text toggle rather than a Material icon — an hdr_on/hdr_off icon
 * name can't be confidently verified to exist in this project's icon set
 * without a real build, and this project has been burned by that guess
 * before (see FlashButton/PhotoTimer's own comments on similar calls).
 * Taps cycle OFF -> ON -> AUTO -> OFF (see CameraViewModel.cycleHdrMode).
 * ON is "HDR" in the active colour: "HDR·ON" is wider than the 48 dp box and
 * wrapped onto two lines on device.
 */
@Composable
fun HdrButton(
    mode: HdrMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val label = when (mode) {
        HdrMode.OFF -> "HDR"
        HdrMode.ON -> "HDR"
        HdrMode.AUTO -> "HDR·A"
    }
    val description = when (mode) {
        HdrMode.OFF -> "HDR off"
        HdrMode.ON -> "HDR on"
        HdrMode.AUTO -> "HDR auto"
    }
    CameraControlBox(onClick = onClick, modifier = modifier.semantics { contentDescription = description }) {
        Text(text = label, style = CameraText.label, color = cameraControlTint(active = mode != HdrMode.OFF), maxLines = 1)
    }
}
