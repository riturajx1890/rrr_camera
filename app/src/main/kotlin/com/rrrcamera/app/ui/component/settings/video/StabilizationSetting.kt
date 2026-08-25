package com.rrrcamera.app.ui.component.settings.video

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rrrcamera.app.ui.component.settings.shared.SettingsToggleRow

@Composable
fun StabilizationSetting(enabled: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    SettingsToggleRow(
        title = "Video stabilization",
        checked = enabled,
        onCheckedChange = onToggle,
        modifier = modifier
    )
}
