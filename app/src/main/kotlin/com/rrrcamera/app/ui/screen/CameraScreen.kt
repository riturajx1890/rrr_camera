package com.rrrcamera.app.ui.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrrcamera.app.ui.component.photo.PhotoControlsBar
import com.rrrcamera.app.ui.component.photo.PhotoShutter
import com.rrrcamera.app.ui.component.shared.ModeBar
import com.rrrcamera.app.ui.component.shared.Viewfinder
import com.rrrcamera.app.viewmodel.CameraViewModel

@Composable
fun CameraScreen(
    cameraViewModel: CameraViewModel,
    modifier: Modifier = Modifier
) {
    val selectedMode by cameraViewModel.selectedMode.collectAsStateWithLifecycle()
    val isCapturing by cameraViewModel.isCapturing.collectAsStateWithLifecycle()
    val config by cameraViewModel.config.collectAsStateWithLifecycle()

    Box(modifier = modifier.fillMaxSize()) {
        // Boxed at 4:3 (matching CameraEngine's ResolutionSelector) and
        // centered, rather than stretched full-screen — the letterbox
        // above/below shows the screen's own black background, matching
        // the standard camera-app layout (viewfinder isn't the full screen).
        Viewfinder(
            cameraViewModel = cameraViewModel,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .align(Alignment.Center)
        )

        PhotoControlsBar(
            flashMode = config.flashMode,
            onFlashClick = cameraViewModel::cycleFlashMode,
            onFlipCameraClick = cameraViewModel::flipCamera,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 16.dp)
        )

        // navigationBars covers both a classic 3-button bar and the gesture
        // inset, so this clears whichever nav mode the device is set to.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ModeBar(
                selectedMode = selectedMode,
                onModeSelected = cameraViewModel::selectMode,
                modifier = Modifier.padding(bottom = 16.dp)
            )
            PhotoShutter(
                onCapture = cameraViewModel::capturePhoto,
                isCapturing = isCapturing
            )
        }
    }
}
