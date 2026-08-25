package com.rrrcamera.app.ui.component.photo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraOnSurface

/** Taps cycle Off -> 3s -> 10s -> Off. */
@Composable
fun PhotoTimer(
    seconds: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Filled.Timer,
            contentDescription = if (seconds > 0) "Timer: ${seconds}s" else "Timer off",
            tint = if (seconds > 0) CameraAccent else CameraOnSurface
        )
        if (seconds > 0) {
            Text(text = "${seconds}s", color = CameraAccent, fontSize = 10.sp)
        }
    }
}
