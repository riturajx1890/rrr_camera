package com.rrrcamera.app.ui.component.shared

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import com.rrrcamera.app.ui.theme.CameraMotion
import com.rrrcamera.app.ui.theme.CameraSize

/**
 * The lens-switch button. Each tap spins the icon a half-turn, so the flip
 * reads as a physical action even before the new preview arrives — the small
 * bit of motion stock cameras use to acknowledge the switch.
 */
@Composable
fun FlipCameraButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    var taps by remember { mutableIntStateOf(0) }
    val rotation by animateFloatAsState(
        targetValue = taps * 180f,
        animationSpec = tween(CameraMotion.FLIP_SPIN_MS),
        label = "flipSpin"
    )
    CameraIconButton(
        icon = Icons.Filled.Cameraswitch,
        contentDescription = "Switch camera",
        onClick = {
            taps++
            onClick()
        },
        modifier = modifier.rotate(rotation),
        enabled = enabled,
        iconSize = CameraSize.iconLarge
    )
}
