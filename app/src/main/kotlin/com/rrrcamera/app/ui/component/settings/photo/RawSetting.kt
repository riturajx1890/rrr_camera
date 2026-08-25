package com.rrrcamera.app.ui.component.settings.photo

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rrrcamera.app.ui.component.settings.shared.SettingsToggleRow

/**
 * Persisted, but genuinely inert — there is no RAW/DNG capture pipeline in
 * this app yet (CameraX's ImageCapture here is JPEG-only; adding a real RAW
 * output stream is a separate, larger feature, not something this toggle
 * can honestly claim to do). The subtitle says so directly rather than
 * silently pretending the switch does something it doesn't.
 */
@Composable
fun RawSetting(enabled: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    SettingsToggleRow(
        title = "Save RAW copy",
        subtitle = "Coming soon — photos still save as JPEG only",
        checked = enabled,
        onCheckedChange = onToggle,
        modifier = modifier
    )
}
