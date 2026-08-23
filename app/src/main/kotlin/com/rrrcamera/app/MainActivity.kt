package com.rrrcamera.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.rrrcamera.app.camera.CameraEngine
import com.rrrcamera.app.camera.VideoRecorder
import com.rrrcamera.app.core.constants.AppStrings
import com.rrrcamera.app.data.repository.CameraRepositoryImpl
import com.rrrcamera.app.data.repository.GalleryRepositoryImpl
import com.rrrcamera.app.domain.usecase.CapturePhotoUseCase
import com.rrrcamera.app.domain.usecase.RecordVideoUseCase
import com.rrrcamera.app.domain.usecase.SwitchLensUseCase
import com.rrrcamera.app.ui.navigation.RRRNavHost
import com.rrrcamera.app.ui.theme.RRRCameraTheme
import com.rrrcamera.app.viewmodel.CameraViewModel
import com.rrrcamera.app.viewmodel.VideoViewModel

class MainActivity : ComponentActivity() {

    // Shared across both ViewModels — CameraViewModel binds this CameraEngine's
    // session, and VideoViewModel's RecordVideoUseCase must record against
    // that same bound session, not a second, never-bound engine instance.
    private val cameraEngine by lazy { CameraEngine(applicationContext) }
    private val videoRecorder by lazy { VideoRecorder(applicationContext) }
    private val cameraRepository by lazy { CameraRepositoryImpl(cameraEngine, videoRecorder) }
    private val galleryRepository by lazy { GalleryRepositoryImpl(applicationContext) }

    private val cameraViewModel: CameraViewModel by viewModels {
        viewModelFactory {
            initializer {
                CameraViewModel(
                    cameraRepository,
                    CapturePhotoUseCase(cameraRepository, galleryRepository),
                    SwitchLensUseCase(cameraRepository)
                )
            }
        }
    }

    private val videoViewModel: VideoViewModel by viewModels {
        viewModelFactory {
            initializer {
                VideoViewModel(RecordVideoUseCase(cameraRepository), galleryRepository)
            }
        }
    }

    private var hasCameraPermission by mutableStateOf(false)

    private val requestPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        hasCameraPermission = grants[Manifest.permission.CAMERA] == true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        hasCameraPermission =
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val hasAudioPermission =
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!hasCameraPermission || !hasAudioPermission) {
            requestPermissions.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
        }

        setContent {
            RRRCameraTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    if (hasCameraPermission) {
                        RRRNavHost(cameraViewModel = cameraViewModel, videoViewModel = videoViewModel)
                    } else {
                        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(AppStrings.PERMISSION_CAMERA_RATIONALE)
                        }
                    }
                }
            }
        }
    }
}
