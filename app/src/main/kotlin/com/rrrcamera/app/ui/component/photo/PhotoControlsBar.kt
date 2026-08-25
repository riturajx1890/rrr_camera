package com.rrrcamera.app.ui.component.photo

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.HdrMode
import com.rrrcamera.app.ui.component.shared.ExposureSlider
import com.rrrcamera.app.ui.component.shared.FlashButton
import com.rrrcamera.app.ui.theme.CameraBackground

private const val TAG = "PhotoControlsBar"

@Composable
fun PhotoControlsBar(
    flashMode: FlashMode,
    photoTimerSeconds: Int,
    exposureCompensation: Int,
    hdrMode: HdrMode,
    onFlashClick: () -> Unit,
    onTimerClick: () -> Unit,
    onExposureChange: (Int) -> Unit,
    onHdrClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    SideEffect {
        Log.d(TAG, "composed — flashMode=$flashMode, timer=${photoTimerSeconds}s, ev=$exposureCompensation, hdrMode=$hdrMode")
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(CameraBackground)
            .padding(horizontal = 16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlashButton(flashMode = flashMode, onClick = onFlashClick)
            PhotoTimer(seconds = photoTimerSeconds, onClick = onTimerClick)
            HdrButton(mode = hdrMode, onClick = onHdrClick)
        }
        ExposureSlider(
            value = exposureCompensation,
            onValueChange = onExposureChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        )
    }
}
