package com.rrrcamera.app.ui.component.shared

import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrrcamera.app.viewmodel.CameraViewModel

@Composable
fun Viewfinder(
    cameraViewModel: CameraViewModel,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val config by cameraViewModel.config.collectAsStateWithLifecycle()
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
        }
    }

    // CameraX's bindToLifecycle ties the session to lifecycleOwner itself
    // (auto stop/resume on background/foreground) — no manual teardown here.
    // Re-keyed on config.lens and config.mode so a lens switch or a Photo<->
    // Video mode change actually rebinds the session (different use cases
    // are bound per mode) instead of only updating inert state.
    LaunchedEffect(lifecycleOwner, config.lens, config.mode) {
        cameraViewModel.startCamera(lifecycleOwner, previewView.surfaceProvider)
    }

    AndroidView(modifier = modifier, factory = { previewView })
}
