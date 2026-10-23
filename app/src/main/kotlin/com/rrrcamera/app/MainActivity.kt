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
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.rrrcamera.app.camera.CameraEngine
import com.rrrcamera.app.core.constants.AppStrings
import com.rrrcamera.app.core.utils.DeviceCameraCache
import com.rrrcamera.app.core.utils.DeviceCapability
import com.rrrcamera.app.core.utils.DeviceTier
import com.rrrcamera.app.data.repository.CameraRepositoryImpl
import com.rrrcamera.app.data.repository.GalleryRepositoryImpl
import com.rrrcamera.app.data.repository.SettingsRepositoryImpl
import com.rrrcamera.app.domain.usecase.ApplyFilterUseCase
import com.rrrcamera.app.domain.usecase.CaptureAutoHdrUseCase
import com.rrrcamera.app.domain.usecase.CaptureHdrUseCase
import com.rrrcamera.app.domain.usecase.CaptureNightUseCase
import com.rrrcamera.app.domain.usecase.CapturePhotoUseCase
import com.rrrcamera.app.domain.usecase.CapturePortraitUseCase
import com.rrrcamera.app.domain.usecase.DetectSceneUseCase
import com.rrrcamera.app.domain.usecase.RecordVideoUseCase
import com.rrrcamera.app.domain.usecase.SwitchLensUseCase
import com.rrrcamera.app.ml.DepthEstimator
import com.rrrcamera.app.ml.NightDenoiser
import com.rrrcamera.app.ml.SceneClassifier
import com.rrrcamera.app.ml.SegmentationEngine
import com.rrrcamera.app.ml.SuperResEngine
import com.rrrcamera.app.ui.navigation.RRRNavHost
import com.rrrcamera.app.ui.theme.RRRCameraTheme
import com.rrrcamera.app.viewmodel.CameraViewModel
import com.rrrcamera.app.viewmodel.FilterViewModel
import com.rrrcamera.app.viewmodel.GalleryViewModel
import com.rrrcamera.app.viewmodel.SettingsViewModel
import com.rrrcamera.app.viewmodel.VideoViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    // Shared across both ViewModels — CameraViewModel binds this CameraEngine's
    // session, and VideoViewModel's RecordVideoUseCase must record against
    // that same open session, not a second, never-opened engine instance.
    // Video recording now lives inside CameraEngine itself (it owns its own
    // VideoRecorder), not as a separate top-level dependency the way CameraX's
    // VideoCapture use case needed one.
    private val cameraEngine by lazy { CameraEngine(applicationContext) }
    private val galleryRepository by lazy { GalleryRepositoryImpl(applicationContext) }
    private val cameraRepository by lazy { CameraRepositoryImpl(applicationContext, cameraEngine, galleryRepository) }
    private val settingsRepository by lazy { SettingsRepositoryImpl(applicationContext) }

    private val deviceTier by lazy { DeviceCapability.overallTier(applicationContext) }

    // Native threads per interpreter. Coroutine parallelism doesn't cap
    // LiteRT's own thread pool, and 4 threads per model competed with the
    // camera thread and RenderThread on smaller devices (design doc 04 §3).
    // Starting values — tune from Perfetto traces.
    private val mlThreads by lazy { if (deviceTier == DeviceTier.HIGH) 4 else 2 }

    // Heavy ML models (MiDaS memory-maps ~63MB). Each engine loads its model
    // on first inference (ModelHost), not when constructed, so building the
    // ViewModels loads nothing. segmentationEngine is shared between
    // Portrait and scene detection (its person-mask coverage is also the
    // PORTRAIT_SUBJECT signal — see SceneClassifier) rather than loading the
    // model twice; ModelHost serialises the two.
    private val segmentationEngine by lazy { SegmentationEngine(applicationContext, mlThreads) }
    private val depthEstimator by lazy { DepthEstimator(applicationContext, mlThreads) }
    private val sceneClassifier by lazy { SceneClassifier(applicationContext, mlThreads) }

    // Step 32: only one MIRNet precision variant exists (see NightDenoiser's
    // doc comment), so tier-gating here means skipping the extra learned
    // pass entirely on LOW-tier devices rather than loading a lighter model
    // — CaptureNightUseCase still produces a real classical-merge-only
    // result when this is null.
    private val nightDenoiser by lazy {
        when (deviceTier) {
            DeviceTier.LOW -> null
            DeviceTier.MID, DeviceTier.HIGH -> NightDenoiser(applicationContext, mlThreads)
        }
    }

    // Step 34: same tier-gating reasoning as nightDenoiser — per-tile
    // super-resolution is real extra work at capture time, skipped on
    // LOW-tier devices (CapturePhotoUseCase falls back to the plain digital
    // zoom result when this is null).
    private val superResEngine by lazy {
        when (deviceTier) {
            DeviceTier.LOW -> null
            DeviceTier.MID, DeviceTier.HIGH -> SuperResEngine(applicationContext, mlThreads)
        }
    }

    // The Night merge still holds one full-res pixel array per frame, so
    // LOW tier is capped at 4 frames (design doc 03 §3.3 budget table).
    private val maxNightFrames by lazy { if (deviceTier == DeviceTier.LOW) 4 else 12 }

    private val cameraViewModel: CameraViewModel by viewModels {
        viewModelFactory {
            initializer {
                val capturePhotoUseCase = CapturePhotoUseCase(cameraRepository, galleryRepository, superResEngine)
                val captureHdrUseCase = CaptureHdrUseCase(cameraRepository, galleryRepository)
                CameraViewModel(
                    cameraRepository,
                    capturePhotoUseCase,
                    captureHdrUseCase,
                    CapturePortraitUseCase(cameraRepository, galleryRepository, segmentationEngine, depthEstimator),
                    CaptureNightUseCase(cameraRepository, galleryRepository, nightDenoiser, maxNightFrames),
                    CaptureAutoHdrUseCase(capturePhotoUseCase, captureHdrUseCase, galleryRepository),
                    DetectSceneUseCase(galleryRepository, segmentationEngine, sceneClassifier),
                    SwitchLensUseCase(cameraRepository),
                    settingsRepository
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

    private val filterViewModel: FilterViewModel by viewModels {
        viewModelFactory {
            initializer { FilterViewModel(ApplyFilterUseCase()) }
        }
    }

    private val settingsViewModel: SettingsViewModel by viewModels {
        viewModelFactory {
            initializer { SettingsViewModel(settingsRepository) }
        }
    }

    private val galleryViewModel: GalleryViewModel by viewModels {
        viewModelFactory {
            initializer { GalleryViewModel(galleryRepository) }
        }
    }

    private var hasCameraPermission by mutableStateOf(false)

    // Polled by the splash screen (see onCreate) — true once
    // DeviceCameraCache.warm() finishes, so the splash stays up for exactly
    // that work and no longer. @Volatile since it's written from a
    // lifecycleScope coroutine and read by the splash system's own polling.
    @Volatile
    private var deviceInfoReady = false

    private val requestPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        // CAMERA is absent from grants when only a different permission was asked for.
        hasCameraPermission = grants[Manifest.permission.CAMERA]
            ?: (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        splashScreen.setKeepOnScreenCondition { !deviceInfoReady }
        lifecycleScope.launch {
            DeviceCameraCache.warm(applicationContext)
            deviceInfoReady = true
        }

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
