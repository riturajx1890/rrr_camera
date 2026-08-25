package com.rrrcamera.app.ui.component.settings.photo

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rrrcamera.app.ui.component.settings.shared.SettingsOptionRow

// Same three values as PhotoTimer's in-camera quick-cycle button
// (0 -> 3 -> 10 -> 0) — one shared value set, edited from either place.
private val TIMER_OPTIONS = listOf(0 to "Off", 3 to "3s", 10 to "10s")

@Composable
fun TimerSetting(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    SettingsOptionRow(
        title = "Default timer",
        options = TIMER_OPTIONS,
        selected = selected,
        onSelect = onSelect,
        modifier = modifier
    )
}
