package com.rrrcamera.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.rrrcamera.app.core.constants.AppStrings
import com.rrrcamera.app.core.utils.DeviceCameraCache
import com.rrrcamera.app.domain.usecase.ApplyFilterUseCase
import com.rrrcamera.app.domain.usecase.CaptureAutoHdrUseCase
import com.rrrcamera.app.domain.usecase.CaptureHdrUseCase
import com.rrrcamera.app.domain.usecase.CaptureNightUseCase
import com.rrrcamera.app.domain.usecase.CapturePhotoUseCase
import com.rrrcamera.app.domain.usecase.CapturePortraitUseCase
import com.rrrcamera.app.domain.usecase.DetectSceneUseCase
import com.rrrcamera.app.domain.usecase.RecordVideoUseCase
import com.rrrcamera.app.domain.usecase.SwitchLensUseCase
import com.rrrcamera.app.ui.navigation.RRRNavHost
import com.rrrcamera.app.ui.theme.RRRCameraTheme
import com.rrrcamera.app.viewmodel.CameraViewModel
import com.rrrcamera.app.viewmodel.FilterViewModel
import com.rrrcamera.app.viewmodel.GalleryViewModel
import com.rrrcamera.app.viewmodel.SettingsViewModel
import com.rrrcamera.app.viewmodel.VideoViewModel

class MainActivity : ComponentActivity() {

    // The object graph is per process, not per Activity: a recreation (dark
    // mode, locale) reuses the same engine, repositories and models.
    private val container get() = (application as RRRCameraApplication).container

    private val cameraViewModel: CameraViewModel by viewModels {
        viewModelFactory {
            initializer {
                with(container) {
                    val capturePhotoUseCase = CapturePhotoUseCase(cameraRepository, galleryRepository, superResEngine, skinSegmenter)
                    val captureHdrUseCase = CaptureHdrUseCase(cameraRepository, galleryRepository)
                    CameraViewModel(
                        cameraRepository,
                        cameraSession,
                        captureCoordinator,
                        capturePhotoUseCase,
                        captureHdrUseCase,
                        CapturePortraitUseCase(cameraRepository, galleryRepository, segmentationEngine, depthEstimator),
                        CaptureNightUseCase(cameraRepository, galleryRepository, maxNightFrames),
                        CaptureAutoHdrUseCase(capturePhotoUseCase, captureHdrUseCase),
                        DetectSceneUseCase(galleryRepository, segmentationEngine, sceneClassifier),
                        SwitchLensUseCase(cameraRepository),
                        settingsRepository
                    )
                }
            }
        }
    }

    private val videoViewModel: VideoViewModel by viewModels {
        viewModelFactory {
            initializer {
                VideoViewModel(RecordVideoUseCase(container.cameraRepository), container.galleryRepository)
            }
        }
    }

    private val filterViewModel: FilterViewModel by viewModels {
        viewModelFactory {
            initializer { FilterViewModel(ApplyFilterUseCase()) }
        }
    }

    private val settingsViewModel: SettingsViewModel by viewModels {
        viewModelFactory {
            initializer { SettingsViewModel(container.settingsRepository) }
        }
    }

    private val galleryViewModel: GalleryViewModel by viewModels {
        viewModelFactory {
            initializer { GalleryViewModel(container.galleryRepository) }
        }
    }

    private var hasCameraPermission by mutableStateOf(false)

    private val requestPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        // CAMERA is absent from grants when only a different permission was asked for.
        hasCameraPermission = grants[Manifest.permission.CAMERA]
            ?: (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // AppContainer started DeviceCameraCache.warm() at process start; the
        // splash stays up for exactly that work and no longer. A recreated
        // Activity finds it already done.
        splashScreen.setKeepOnScreenCondition { !DeviceCameraCache.warmed.value }

        hasCameraPermission =
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        // API 24–28 save photos and videos into DCIM/Camera directly (no
        // scoped storage), which needs this at runtime — it was declared in
        // the manifest but never requested, so every save failed there.
        val wanted = buildList {
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        val missing = wanted.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            requestPermissions.launch(missing.toTypedArray())
        }

        setContent {
            RRRCameraTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    if (hasCameraPermission) {
                        RRRNavHost(
                            cameraViewModel = cameraViewModel,
                            videoViewModel = videoViewModel,
                            filterViewModel = filterViewModel,
                            settingsViewModel = settingsViewModel,
                            galleryViewModel = galleryViewModel
                        )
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
