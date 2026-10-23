package com.rrrcamera.app.ui.component.photo

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.rrrcamera.app.ui.component.shared.CameraControlBox
import com.rrrcamera.app.ui.component.shared.cameraControlTint
import com.rrrcamera.app.ui.theme.CameraSize
import com.rrrcamera.app.ui.theme.CameraSpacing
import com.rrrcamera.app.ui.theme.CameraText

/** Taps cycle Off -> 3s -> 10s -> Off. The seconds sit as a small tag on the icon, so the control keeps one size. */
@Composable
fun PhotoTimer(
    seconds: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val active = seconds > 0
    CameraControlBox(onClick = onClick, modifier = modifier) {
        Box {
            Icon(
                imageVector = Icons.Filled.Timer,
                contentDescription = if (active) "Timer: ${seconds}s" else "Timer off",
                tint = cameraControlTint(active),
                modifier = Modifier.size(CameraSize.icon)
            )
            if (active) {
                Text(
                    text = "$seconds",
                    style = CameraText.badge,
                    color = cameraControlTint(active),
                    modifier = Modifier.align(Alignment.BottomEnd).offset(x = CameraSpacing.sm, y = CameraSpacing.xs)
                )
            }
        }
    }
}
