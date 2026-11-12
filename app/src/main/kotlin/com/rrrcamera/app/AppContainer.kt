package com.rrrcamera.app

import android.content.Context
import android.util.Log
import com.rrrcamera.app.camera.CameraEngine
import com.rrrcamera.app.camera.session.CameraSessionController
import com.rrrcamera.app.camera.session.cameraAvailability
import com.rrrcamera.app.data.datasource.LocationSource
import com.rrrcamera.app.domain.capture.CaptureCoordinator
import com.rrrcamera.app.domain.usecase.CaptureOutcome
import com.rrrcamera.app.core.utils.DeviceCameraCache
import com.rrrcamera.app.core.utils.DeviceCapability
import com.rrrcamera.app.core.utils.DeviceTier
import com.rrrcamera.app.data.repository.CameraRepositoryImpl
import com.rrrcamera.app.data.repository.GalleryRepositoryImpl
import com.rrrcamera.app.data.repository.SettingsRepositoryImpl
import com.rrrcamera.app.ml.DepthEstimator
import com.rrrcamera.app.ml.SceneClassifier
import com.rrrcamera.app.ml.SegmentationEngine
import com.rrrcamera.app.ml.SkinSegmenter
import com.rrrcamera.app.ml.SuperResEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private const val TAG = "AppContainer"
private const val SUPER_RES_ENABLED = false

/**
 * The app's object graph, one per process (design doc 01 §4.1, doc 04 §5).
 * It used to be `by lazy` fields on MainActivity, so any Activity
 * recreation (dark mode, locale, font size — the portrait lock doesn't stop
 * these) had its own graph, while the retained ViewModels kept the first.
 *
 * Every member is lazy: building the container loads nothing, and a plain
 * photo never waits on an ML model. There is no production shutdown — the
 * container lives as long as the process; memory pressure only evicts
 * models ([evictModels]).
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    /** Outlives every screen; used for work that must finish even if no UI is collecting. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        // First in the init order (doc 04 §5): the splash waits on this, and only on this.
        appScope.launch { DeviceCameraCache.warm(appContext) }
    }

    // Shared by both camera ViewModels: VideoViewModel records against the
    // same open session CameraViewModel binds.
    val cameraEngine by lazy { CameraEngine(appContext) }
    val galleryRepository by lazy { GalleryRepositoryImpl(appContext) }
    val settingsRepository by lazy { SettingsRepositoryImpl(appContext) }
    val locationSource by lazy { LocationSource(appContext) }
    val cameraRepository by lazy {
        CameraRepositoryImpl(
            cameraEngine, settingsRepository, appScope,
            location = locationSource::current,
            refreshLocation = locationSource::refresh
        )
    }

    // Opens and closes the camera for every screen (design doc 02). On Main:
    // the repository's state is Main-confined.
    val cameraSession by lazy {
        CameraSessionController(
            cameraRepository,
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            cameraAvailable = cameraAvailability(appContext)
        )
    }

    // Takes shots and processes them in the background, past any screen (design doc 03 §3.5).
    val captureCoordinator by lazy { CaptureCoordinator<CaptureOutcome>(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) }

    val deviceTier by lazy { DeviceCapability.overallTier(appContext) }

    // Native threads per interpreter. Coroutine parallelism doesn't cap
    // LiteRT's own thread pool, and 4 threads per model competed with the
    // camera thread and RenderThread on smaller devices (design doc 04 §3).
    // Starting values — tune from Perfetto traces.
    private val mlThreads by lazy { if (deviceTier == DeviceTier.HIGH) 4 else 2 }

    // Heavy ML models (MiDaS memory-maps ~63MB). Each engine loads its model
    // on first inference (ModelHost), not when constructed. segmentationEngine
    // is shared between Portrait and scene detection (its person-mask
    // coverage is also the PORTRAIT_SUBJECT signal — see SceneClassifier)
    // rather than loading the model twice; ModelHost serialises the two.
    // Held as Lazy objects so evictModels can skip engines never built.
    private val lazySegmentation = lazy { SegmentationEngine(appContext, mlThreads) }
    private val lazyDepth = lazy { DepthEstimator(appContext, mlThreads) }
    private val lazyScene = lazy { SceneClassifier(appContext, mlThreads) }
    // Skin and hair per pixel, only on shots with a face (plan PLAN_SKIN_AND_ZOOM S2).
    private val lazySkin = lazy { SkinSegmenter(appContext, mlThreads) }
    val segmentationEngine by lazySegmentation
    val depthEstimator by lazyDepth
    val sceneClassifier by lazyScene
    val skinSegmenter by lazySkin

    // Off (plan PLAN_SKIN_AND_ZOOM Z1.1): SuperResEngine works on a 400×300
    // copy of the whole photo and saves its 1600×1200 upscale, so zoomed
    // photos got invented detail from a tiny image — the same failure as
    // MIRNet in Night. CapturePhotoUseCase keeps the plain crop + clean-up
    // until multi-frame zoom (Z1.2) or a native-resolution version (Z1.3).
    // Set SUPER_RES_ENABLED to bring it back for comparisons.
    private val lazySuperRes = lazy {
        when {
            !SUPER_RES_ENABLED || deviceTier == DeviceTier.LOW -> null
            else -> SuperResEngine(appContext, mlThreads)
        }
    }
    val superResEngine by lazySuperRes

    // The Night merge holds one full-res pixel array per frame, so LOW tier
    // is capped at 4 frames (design doc 03 §3.3); others are trimmed to the
    // free heap at merge time (nightFramesThatFit).
    val maxNightFrames by lazy { if (deviceTier == DeviceTier.LOW) 4 else 12 }

    /**
     * Closes every loaded model (design doc 04 §3). A model in use finishes
     * its inference first — ModelHost.evict queues behind the lease — and
     * the next lease reloads it, so a Portrait shot running when the app is
     * backgrounded still completes. Models that were never loaded stay
     * unloaded: only already-built engines are touched.
     */
    fun evictModels() {
        val closers = buildList<suspend () -> Unit> {
            if (lazySegmentation.isInitialized()) add { segmentationEngine.close() }
            if (lazyDepth.isInitialized()) add { depthEstimator.close() }
            if (lazyScene.isInitialized()) add { sceneClassifier.close() }
            if (lazySkin.isInitialized()) add { skinSegmenter.close() }
            if (lazySuperRes.isInitialized()) superResEngine?.let { engine -> add { engine.close() } }
        }
        if (closers.isEmpty()) return
        Log.i(TAG, "evicting ${closers.size} model host(s)")
        // One coroutine per model: a model mid-inference must not hold up the others.
        closers.forEach { close ->
            appScope.launch { runCatching { close() }.onFailure { Log.w(TAG, "evict failed: ${it.message}") } }
        }
    }
}
