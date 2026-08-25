package com.rrrcamera.app.ui.component.video

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraOnSurface

@Composable
fun StabilizationButton(
    isOn: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Icon(
        imageVector = Icons.Filled.Vibration,
        contentDescription = if (isOn) "Stabilization on" else "Stabilization off",
        tint = when {
            !enabled -> CameraOnSurface.copy(alpha = 0.3f)
            isOn -> CameraAccent
            else -> CameraOnSurface
        },
        modifier = modifier
            .clickable(enabled = enabled, onClick = onClick)
            .padding(8.dp)
    )
}
