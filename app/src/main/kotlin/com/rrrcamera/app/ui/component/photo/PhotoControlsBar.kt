package com.rrrcamera.app.ui.component.photo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoFilter
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.HdrMode
import com.rrrcamera.app.ui.component.shared.FlashButton

/** Top bar shown above the viewfinder in Photo mode — filter picker, flash, timer, HDR, and settings, matching the reference app's layout. The old always-visible exposure slider now lives as a collapsible overlay on the viewfinder itself (see CameraScreen). */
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
            .heightIn(min = 64.dp)
            .padding(horizontal = 20.dp)
            .padding(top = 14.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onFilterClick,
            modifier = Modifier.size(40.dp).clip(CircleShape)
        ) {
            Icon(imageVector = Icons.Filled.PhotoFilter, contentDescription = "Filters", tint = Color.White)
        }

        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FlashButton(flashMode = flashMode, onClick = onFlashClick)
            PhotoTimer(seconds = photoTimerSeconds, onClick = onTimerClick)
            HdrButton(mode = hdrMode, onClick = onHdrClick)
        }

        IconButton(
            onClick = onSettingsClick,
            modifier = Modifier.size(40.dp).clip(CircleShape)
        ) {
            Icon(imageVector = Icons.Filled.Settings, contentDescription = "Settings", tint = Color.White)
        }
    }
}
