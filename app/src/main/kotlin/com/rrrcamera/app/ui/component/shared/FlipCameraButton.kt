package com.rrrcamera.app.ui.component.shared

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rrrcamera.app.ui.theme.CameraSize

@Composable
fun FlipCameraButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    CameraIconButton(
        icon = Icons.Filled.Cameraswitch,
        contentDescription = "Switch camera",
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        iconSize = CameraSize.iconLarge
    )
}
