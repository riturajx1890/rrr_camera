package com.rrrcamera.app.ui.component.video

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.rrrcamera.app.camera.VideoOptions
import com.rrrcamera.app.data.model.VideoQuality
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraBackground
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraOnSurfaceMuted
import com.rrrcamera.app.ui.theme.CameraRadius
import com.rrrcamera.app.ui.theme.CameraSpacing
import com.rrrcamera.app.ui.theme.CameraSurfaceVariant

/**
 * The panel triggered by the "1080P 30" chip in VideoControlsBar. Rendered
 * by CameraScreen as an overlay floating on top of the live preview — a
 * translucent scrim, not an opaque panel — so the camera feed stays
 * visible underneath, matching the rest of the Video mode UI.
 *
 * Shows only the resolutions this camera can record, and only the frame
 * rates it can record at the selected one (plan PLAN_VIDEO V2).
 */
@Composable
fun VideoResolutionPicker(
    selectedQuality: VideoQuality,
    selectedFps: Int,
    onQualitySelected: (VideoQuality) -> Unit,
    onFpsSelected: (Int) -> Unit,
    /** What this camera can record (VideoOptions); empty when unknown, then every option is shown. */
    options: Map<VideoQuality, List<Int>> = emptyMap(),
    modifier: Modifier = Modifier
) {
    val qualities = if (options.isEmpty()) VideoQuality.entries else VideoQuality.entries.filter { it in options }
    val frameRates = options[selectedQuality] ?: VideoOptions.FRAME_RATES
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = CameraAlpha.scrimStrong))
            .padding(CameraSpacing.lg)
    ) {
        Text(
            text = "Current resolution and frame rate",
            color = CameraOnSurface,
            modifier = Modifier.padding(bottom = CameraSpacing.md)
        )

        Row(horizontalArrangement = Arrangement.spacedBy(CameraSpacing.sm), modifier = Modifier.fillMaxWidth()) {
            qualities.forEach { quality ->
                OptionPill(
                    text = quality.label,
                    selected = quality == selectedQuality,
                    modifier = Modifier.weight(1f)
                ) { onQualitySelected(quality) }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(CameraSpacing.sm),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = CameraSpacing.sm)
        ) {
            frameRates.forEach { fps ->
                OptionPill(
                    text = "$fps fps",
                    selected = fps == selectedFps,
                    modifier = Modifier.weight(1f)
                ) { onFpsSelected(fps) }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = CameraSpacing.lg), color = CameraSurfaceVariant)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "Default quality", color = CameraOnSurface)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val qualityLabel = selectedQuality.label
                Text(text = "$qualityLabel at $selectedFps fps", color = CameraOnSurfaceMuted)
                Icon(imageVector = Icons.Filled.ChevronRight, contentDescription = null, tint = CameraOnSurfaceMuted)
            }
        }
    }
}

@Composable
private fun OptionPill(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(CameraRadius.md))
            .background(if (selected) CameraAccent else CameraSurfaceVariant)
            .clickable(onClick = onClick)
            .padding(vertical = CameraSpacing.md),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (selected) CameraBackground else CameraOnSurface,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}
