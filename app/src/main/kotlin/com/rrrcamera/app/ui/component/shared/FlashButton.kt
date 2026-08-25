package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraOnSurface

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
    Icon(
        imageVector = icon,
        contentDescription = "Flash: $flashMode",
        tint = if (flashMode == FlashMode.ON) CameraAccent else CameraOnSurface,
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(8.dp)
    )
}
