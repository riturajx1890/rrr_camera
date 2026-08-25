package com.rrrcamera.app.ui.component.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrrcamera.app.data.model.HdrMode
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraSurfaceVariant

/**
 * Plain text toggle rather than a Material icon — an hdr_on/hdr_off icon
 * name can't be confidently verified to exist in this project's icon set
 * without a real build, and this project has been burned by that guess
 * before (see FlashButton/PhotoTimer's own comments on similar calls).
 * Taps cycle OFF -> ON -> AUTO -> OFF (see CameraViewModel.cycleHdrMode) —
 * same underlying persisted HdrMode Step 37's HdrSetting in the Settings
 * screen edits, this is just the quick in-camera way to change it.
 */
@Composable
fun HdrButton(
    mode: HdrMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val label = when (mode) {
        HdrMode.OFF -> "HDR"
        HdrMode.ON -> "HDR·ON"
        HdrMode.AUTO -> "HDR·A"
    }
    Text(
        text = label,
        color = if (mode == HdrMode.OFF) CameraOnSurface else CameraAccent,
        fontWeight = if (mode == HdrMode.OFF) FontWeight.Normal else FontWeight.Bold,
        fontSize = 12.sp,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (mode == HdrMode.OFF) CameraSurfaceVariant.copy(alpha = 0.3f) else CameraSurfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    )
}
