package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrrcamera.app.ui.component.settings.isp.JpegQualitySetting
import com.rrrcamera.app.ui.component.settings.photo.GridSetting
import com.rrrcamera.app.ui.component.settings.photo.LocationSetting
import com.rrrcamera.app.ui.component.settings.photo.HdrSetting
import com.rrrcamera.app.ui.component.settings.photo.TimerSetting
import com.rrrcamera.app.ui.component.settings.video.FpsSetting
import com.rrrcamera.app.ui.component.settings.video.ResolutionSetting
import com.rrrcamera.app.ui.component.settings.video.StabilizationSetting
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraBackground
import com.rrrcamera.app.ui.theme.CameraSurfaceVariant
import com.rrrcamera.app.viewmodel.SettingsViewModel

/**
 * Bottom sheet presentation of Settings (reusing the exact same
 * SettingsViewModel + per-setting components Step 36/37 built) — replaces
 * the earlier full-screen navigation route, matching the reference app's
 * layout. The individual setting composables and their persistence are
 * unchanged; only how they're presented changed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    settingsViewModel: SettingsViewModel,
    onDismiss: () -> Unit,
    sheetState: SheetState
) {
    val settings by settingsViewModel.settings.collectAsStateWithLifecycle()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CameraBackground
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = "CAMERA SETTINGS",
                color = CameraAccent,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            JpegQualitySetting(selected = settings.jpegQuality, onSelect = settingsViewModel::setJpegQuality)
            HdrSetting(selected = settings.hdrMode, onSelect = settingsViewModel::setHdrMode)
            TimerSetting(selected = settings.timerSeconds, onSelect = settingsViewModel::setTimerSeconds)
            GridSetting(enabled = settings.gridEnabled, onToggle = settingsViewModel::setGridEnabled)
            LocationSetting(enabled = settings.saveLocation, onToggle = settingsViewModel::setSaveLocation)
            // RawSetting is hidden until a RAW pipeline exists — a toggle that does nothing
            // isn't a feature (image-quality plan U-Frag.1, UI plan U2.5).

            HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp), color = CameraSurfaceVariant)

            ResolutionSetting(selected = settings.videoQuality, onSelect = settingsViewModel::setVideoQuality)
            FpsSetting(selected = settings.videoFps, onSelect = settingsViewModel::setVideoFps)
            StabilizationSetting(enabled = settings.stabilizationEnabled, onToggle = settingsViewModel::setStabilizationEnabled)
        }
    }
}
