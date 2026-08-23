package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraSurfaceVariant

/** Taps cycle OFF -> AUTO -> ON -> OFF. */
@Composable
fun FlashButton(
    flashMode: FlashMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val label = when (flashMode) {
        FlashMode.OFF -> "Flash Off"
        FlashMode.AUTO -> "Flash Auto"
        FlashMode.ON -> "Flash On"
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(CameraSurfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(text = label, color = CameraOnSurface)
    }
}
