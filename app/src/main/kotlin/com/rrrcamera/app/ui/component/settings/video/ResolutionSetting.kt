package com.rrrcamera.app.ui.component.settings.video

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rrrcamera.app.data.model.VideoQuality
import com.rrrcamera.app.ui.component.settings.shared.SettingsOptionRow

// Same three values/labels as VideoResolutionPicker's in-camera quick picker
// — one canonical option set, not two independently-invented ones.
private val QUALITIES = listOf(
    VideoQuality.HD to "720p",
    VideoQuality.FHD to "1080p",
    VideoQuality.UHD to "4K"
)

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
