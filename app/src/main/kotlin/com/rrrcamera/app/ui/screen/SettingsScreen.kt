package com.rrrcamera.app.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrrcamera.app.ui.component.settings.isp.JpegQualitySetting
import com.rrrcamera.app.ui.component.settings.photo.GridSetting
import com.rrrcamera.app.ui.component.settings.photo.HdrSetting
import com.rrrcamera.app.ui.component.settings.photo.RawSetting
import com.rrrcamera.app.ui.component.settings.photo.TimerSetting
import com.rrrcamera.app.ui.component.settings.video.FpsSetting
import com.rrrcamera.app.ui.component.settings.video.ResolutionSetting
import com.rrrcamera.app.ui.component.settings.video.StabilizationSetting
import com.rrrcamera.app.ui.theme.CameraBackground
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraOnSurfaceMuted
import com.rrrcamera.app.ui.theme.CameraSurfaceVariant
import com.rrrcamera.app.viewmodel.SettingsViewModel

@Composable
fun SettingsScreen(
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val settings by settingsViewModel.settings.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CameraBackground)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = CameraOnSurface)
            }
            Text(
                text = "Settings",
                color = CameraOnSurface,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            SectionLabel("Photo")
            JpegQualitySetting(selected = settings.jpegQuality, onSelect = settingsViewModel::setJpegQuality)
            HdrSetting(selected = settings.hdrMode, onSelect = settingsViewModel::setHdrMode)
            TimerSetting(selected = settings.timerSeconds, onSelect = settingsViewModel::setTimerSeconds)
            GridSetting(enabled = settings.gridEnabled, onToggle = settingsViewModel::setGridEnabled)
            RawSetting(enabled = settings.rawEnabled, onToggle = settingsViewModel::setRawEnabled)

            HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp), color = CameraSurfaceVariant)

            SectionLabel("Video")
            ResolutionSetting(selected = settings.videoQuality, onSelect = settingsViewModel::setVideoQuality)
            FpsSetting(selected = settings.videoFps, onSelect = settingsViewModel::setVideoFps)
            StabilizationSetting(enabled = settings.stabilizationEnabled, onToggle = settingsViewModel::setStabilizationEnabled)

            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        color = CameraOnSurfaceMuted,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
    )
}
