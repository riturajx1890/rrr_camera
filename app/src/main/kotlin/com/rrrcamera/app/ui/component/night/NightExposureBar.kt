package com.rrrcamera.app.ui.component.night

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraSpacing
import com.rrrcamera.app.ui.theme.CameraText

// Burst-length options, not a literal shutter speed — what CaptureNightUseCase
// actually controls is how many frames get merged (see NightMerge). Each
// additional frame is real, roughly sqrt(N), noise reduction, not a
// fabricated scale. Labeled like a duration/exposure-time control since
// that's the familiar framing every phone's night mode uses, even though
// what's actually selected is burst length, not an exposure time in seconds.
private val FRAME_COUNTS = listOf(3, 6, 9, 12)

@Composable
fun NightExposureBar(
    selectedFrameCount: Int,
    onFrameCountSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    // Disabled during a burst like the mode bar: the count is read when the shutter is pressed.
    Row(
        modifier = modifier.alpha(if (enabled) 1f else CameraAlpha.disabled),
        horizontalArrangement = Arrangement.spacedBy(CameraSpacing.xl)
    ) {
        for (count in FRAME_COUNTS) {
            val isSelected = count == selectedFrameCount
            Text(
                text = "${count}f",
                color = if (isSelected) CameraAccent else CameraOnSurface.copy(alpha = CameraAlpha.muted),
                style = CameraText.label,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.clickable(enabled = enabled) { onFrameCountSelected(count) }
            )
        }
    }
}
