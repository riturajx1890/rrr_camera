package com.rrrcamera.app.ui.component.settings.video

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rrrcamera.app.data.model.VideoQuality
import com.rrrcamera.app.ui.component.settings.shared.SettingsOptionRow

// Every resolution, with the same labels as the in-camera picker. This is the
// preferred default; a camera that can.t record it uses the closest it can.
private val QUALITIES = VideoQuality.entries.map { it to it.label }

@Composable
fun ResolutionSetting(selected: VideoQuality, onSelect: (VideoQuality) -> Unit, modifier: Modifier = Modifier) {
    SettingsOptionRow(
        title = "Default video resolution",
        options = QUALITIES,
        selected = selected,
        onSelect = onSelect,
        modifier = modifier
    )
}
