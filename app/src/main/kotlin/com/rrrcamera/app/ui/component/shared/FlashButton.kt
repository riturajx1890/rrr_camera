package com.rrrcamera.app.ui.component.shared

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rrrcamera.app.data.model.FlashMode

/** Taps cycle OFF -> AUTO -> ON -> OFF. */
@Composable
fun FlashButton(
    flashMode: FlashMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val icon = when (flashMode) {
        FlashMode.OFF -> Icons.Filled.FlashOff
        FlashMode.AUTO -> Icons.Filled.FlashAuto
        FlashMode.ON -> Icons.Filled.FlashOn
    }
    val label = when (flashMode) {
        FlashMode.OFF -> "Flash off"
        FlashMode.AUTO -> "Flash auto"
        FlashMode.ON -> "Flash on"
    }
    CameraIconButton(
        icon = icon,
        contentDescription = label,
        onClick = onClick,
        modifier = modifier,
        active = flashMode == FlashMode.ON
    )
}
