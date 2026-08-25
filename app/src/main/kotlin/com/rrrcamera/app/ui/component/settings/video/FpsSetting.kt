package com.rrrcamera.app.ui.component.settings.video

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rrrcamera.app.ui.component.settings.shared.SettingsOptionRow

private val FPS_OPTIONS = listOf(30, 60)

@Composable
fun FpsSetting(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    SettingsOptionRow(
        title = "Default frame rate",
        options = FPS_OPTIONS.map { it to "$it fps" },
        selected = selected,
        onSelect = onSelect,
        modifier = modifier
    )
}
