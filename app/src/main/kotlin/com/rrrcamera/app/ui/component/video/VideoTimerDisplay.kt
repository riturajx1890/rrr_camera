package com.rrrcamera.app.ui.component.video

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraRadius
import com.rrrcamera.app.ui.theme.CameraRecordRed
import com.rrrcamera.app.ui.theme.CameraSize
import com.rrrcamera.app.ui.theme.CameraSpacing

@Composable
fun VideoTimerDisplay(
    durationMillis: Long,
    modifier: Modifier = Modifier
) {
    val totalSeconds = durationMillis / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    val text = "%d:%02d".format(minutes, seconds)

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(CameraRadius.pill))
            .background(Color.Black.copy(alpha = CameraAlpha.scrimStrong))
            .border(width = CameraSize.hairline, color = Color.White.copy(alpha = CameraAlpha.outline), shape = RoundedCornerShape(CameraRadius.pill))
            .padding(horizontal = CameraSpacing.lg, vertical = CameraSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CameraSpacing.sm)
    ) {
        Box(
            modifier = Modifier
                .size(CameraSpacing.sm)
                .clip(CircleShape)
                .background(CameraRecordRed)
        )
        Text(text = text, color = CameraOnSurface, fontWeight = FontWeight.Bold)
    }
}
