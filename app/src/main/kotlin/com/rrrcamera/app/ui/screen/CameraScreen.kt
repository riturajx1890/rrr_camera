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
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.ui.component.photo.PhotoControlsBar
import com.rrrcamera.app.ui.component.photo.PhotoShutter
import com.rrrcamera.app.ui.component.shared.ModeBar
import com.rrrcamera.app.ui.component.shared.Viewfinder
import com.rrrcamera.app.ui.component.video.VideoShutter
import com.rrrcamera.app.viewmodel.CameraViewModel
import com.rrrcamera.app.viewmodel.VideoViewModel

@Composable
fun CameraScreen(
    cameraViewModel: CameraViewModel,
    videoViewModel: VideoViewModel,
    modifier: Modifier = Modifier
) {
    val isCapturing by cameraViewModel.isCapturing.collectAsStateWithLifecycle()
    val config by cameraViewModel.config.collectAsStateWithLifecycle()
    val isRecording by videoViewModel.isRecording.collectAsStateWithLifecycle()

    // Boxed to match whatever CameraEngine is actually recording — 4:3 for
    // photo, 16:9 for video — rather than a fixed ratio that would mismatch
    // the recorded frame in one of the two modes.
    val previewAspectRatio = if (config.mode == CaptureMode.VIDEO) 9f / 16f else 3f / 4f

    Box(modifier = modifier.fillMaxSize()) {
        Viewfinder(
            cameraViewModel = cameraViewModel,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(previewAspectRatio)
                .align(Alignment.Center)
        )

        // Flash/flip only make sense for stills right now — Video gets its
        // own controls bar in Step 09.
        if (config.mode == CaptureMode.PHOTO) {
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
        }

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
                selectedMode = config.mode,
                onModeSelected = cameraViewModel::selectMode,
                isRecording = isRecording,
                modifier = Modifier.padding(bottom = 16.dp)
            )
            if (config.mode == CaptureMode.VIDEO) {
                VideoShutter(
                    onStartRecording = videoViewModel::startRecording,
                    onStopRecording = videoViewModel::stopRecording,
                    isRecording = isRecording
                )
            } else {
                PhotoShutter(
                    onCapture = cameraViewModel::capturePhoto,
                    isCapturing = isCapturing
                )
            }
        }
    }
}
