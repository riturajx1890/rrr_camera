package com.rrrcamera.app.ui.component.video

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rrrcamera.app.ui.component.shared.CameraIconButton

@Composable
fun StabilizationButton(
    isOn: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    CameraIconButton(
        icon = Icons.Filled.Vibration,
        contentDescription = if (isOn) "Stabilization on" else "Stabilization off",
        onClick = onClick,
        modifier = modifier,
        active = isOn,
        enabled = enabled
    )
}
