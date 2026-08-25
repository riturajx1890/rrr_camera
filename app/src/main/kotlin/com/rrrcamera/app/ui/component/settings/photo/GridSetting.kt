package com.rrrcamera.app.ui.component.settings.photo

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rrrcamera.app.ui.component.settings.shared.SettingsToggleRow

@Composable
fun GridSetting(enabled: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    SettingsToggleRow(
        title = "Grid overlay",
        checked = enabled,
        onCheckedChange = onToggle,
        modifier = modifier
    )
}
