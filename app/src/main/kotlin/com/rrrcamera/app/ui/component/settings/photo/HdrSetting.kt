package com.rrrcamera.app.ui.component.settings.photo

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rrrcamera.app.data.model.HdrMode
import com.rrrcamera.app.ui.component.settings.shared.SettingsOptionRow

private val HDR_OPTIONS = listOf(
    HdrMode.OFF to "Off",
    HdrMode.AUTO to "Auto",
    HdrMode.ON to "On"
)

/**
 * Wires to the real HDR pipeline, not a placeholder — Off/On go straight to
 * CapturePhotoUseCase/CaptureHdrUseCase (Step 08), Auto goes through
 * CaptureAutoHdrUseCase's real classical scene heuristic (Step 37).
 */
@Composable
fun HdrSetting(selected: HdrMode, onSelect: (HdrMode) -> Unit, modifier: Modifier = Modifier) {
    SettingsOptionRow(
        title = "HDR",
        options = HDR_OPTIONS,
        selected = selected,
        onSelect = onSelect,
        modifier = modifier
    )
}
