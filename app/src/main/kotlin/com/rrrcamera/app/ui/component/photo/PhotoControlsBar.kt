package com.rrrcamera.app.ui.component.photo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoFilter
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.HdrMode
import com.rrrcamera.app.ui.component.shared.CameraIconButton
import com.rrrcamera.app.ui.component.shared.FlashButton
import com.rrrcamera.app.ui.theme.CameraSize
import com.rrrcamera.app.ui.theme.CameraSpacing

/** Top bar shown above the viewfinder in Photo mode — filter picker, flash, timer, HDR, and settings, evenly spaced. The exposure slider lives as a collapsible overlay on the viewfinder itself (see CameraScreen). */
@Composable
fun PhotoControlsBar(
    flashMode: FlashMode,
    photoTimerSeconds: Int,
    hdrMode: HdrMode,
    onFlashClick: () -> Unit,
    onTimerClick: () -> Unit,
    onHdrClick: () -> Unit,
    onFilterClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = CameraSize.topBarMinHeight)
            .padding(horizontal = CameraSpacing.lg, vertical = CameraSpacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CameraIconButton(icon = Icons.Filled.PhotoFilter, contentDescription = "Filters", onClick = onFilterClick)
        FlashButton(flashMode = flashMode, onClick = onFlashClick)
        PhotoTimer(seconds = photoTimerSeconds, onClick = onTimerClick)
        HdrButton(mode = hdrMode, onClick = onHdrClick)
        CameraIconButton(icon = Icons.Filled.Settings, contentDescription = "Settings", onClick = onSettingsClick)
    }
}
