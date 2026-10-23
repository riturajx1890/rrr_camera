package com.rrrcamera.app.ui.component.video

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.rrrcamera.app.data.model.VideoQuality
import com.rrrcamera.app.ui.component.shared.cameraControlTint
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraBackground
import com.rrrcamera.app.ui.theme.CameraOnSurfaceMuted
import com.rrrcamera.app.ui.theme.CameraRadius
import com.rrrcamera.app.ui.theme.CameraSize
import com.rrrcamera.app.ui.theme.CameraSpacing
import com.rrrcamera.app.ui.theme.CameraText

private const val TAG = "VideoControlsBar"

/**
 * The black strip above the live preview — stays fixed, unlike the rest of
 * the Video UI which floats over the camera feed. resolution/fps/
 * stabilization go non-interactive and dim while recording (rebinding the
 * session mid-recording would corrupt the clip), and the timer takes over
 * the middle space instead of the bar disappearing or losing its background.
 *
 * The resolution/fps picker itself is NOT rendered here — CameraScreen
 * renders it as an overlay on top of the preview (see
 * VIDEO_SETTINGS_OVERLAY in the UI spec), so only the expanded/toggle state
 * is threaded through.
 */
@Composable
fun VideoControlsBar(
    selectedQuality: VideoQuality,
    selectedFps: Int,
    stabilizationEnabled: Boolean,
    isRecording: Boolean,
    recordingDurationMillis: Long,
    onTogglePicker: () -> Unit,
    onStabilizationClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    SideEffect {
        Log.d(TAG, "composed — quality=$selectedQuality fps=$selectedFps stab=$stabilizationEnabled recording=$isRecording")
    }

    Row(
        modifier = modifier
            .background(CameraBackground)
            .fillMaxWidth()
            .heightIn(min = CameraSize.topBarMinHeight)
            .padding(horizontal = CameraSpacing.lg, vertical = CameraSpacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StabilizationButton(
            isOn = stabilizationEnabled,
            onClick = onStabilizationClick,
            enabled = !isRecording
        )

        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (isRecording) {
                VideoTimerDisplay(durationMillis = recordingDurationMillis)
            }
        }

        val qualityLabel = when (selectedQuality) {
            VideoQuality.HD -> "720P"
            VideoQuality.FHD -> "1080P"
            VideoQuality.UHD -> "4K"
        }
        val chipColor = if (isRecording) CameraOnSurfaceMuted.copy(alpha = CameraAlpha.faint) else CameraOnSurfaceMuted
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(CameraRadius.sm))
                .border(width = CameraSize.hairline, color = chipColor, shape = RoundedCornerShape(CameraRadius.sm))
                .clickable(enabled = !isRecording) { onTogglePicker() }
                .padding(horizontal = CameraSpacing.sm, vertical = CameraSpacing.xs)
        ) {
            Text(
                text = "$qualityLabel  $selectedFps",
                style = CameraText.label,
                color = cameraControlTint(enabled = !isRecording)
            )
        }
    }
}
