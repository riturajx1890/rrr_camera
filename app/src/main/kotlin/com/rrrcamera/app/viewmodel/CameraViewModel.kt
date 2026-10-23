package com.rrrcamera.app.viewmodel

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.graphics.SurfaceTexture
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrrcamera.app.data.model.AppSettings
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.HdrMode
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.model.SceneType
import com.rrrcamera.app.data.model.VideoQuality
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.data.repository.SettingsRepository
import com.rrrcamera.app.domain.usecase.CaptureAutoHdrUseCase
import com.rrrcamera.app.domain.usecase.CaptureHdrUseCase
import com.rrrcamera.app.domain.usecase.CaptureNightUseCase
import com.rrrcamera.app.domain.usecase.CapturePhotoUseCase
import com.rrrcamera.app.domain.usecase.CapturePortraitUseCase
import com.rrrcamera.app.domain.usecase.DetectSceneUseCase
import com.rrrcamera.app.domain.usecase.SwitchLensUseCase
import com.rrrcamera.app.profiles.BaseFilter
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "CameraViewModel"
private const val DEFAULT_NIGHT_FRAME_COUNT = 6
private const val CAPTURE_FAILED_MESSAGE = "Photo couldn't be saved — try again"

class CameraViewModel(
    private val cameraRepository: CameraRepository,
    private val capturePhotoUseCase: CapturePhotoUseCase,
    private val captureHdrUseCase: CaptureHdrUseCase,
    private val capturePortraitUseCase: CapturePortraitUseCase,
    private val captureNightUseCase: CaptureNightUseCase,
    private val captureAutoHdrUseCase: CaptureAutoHdrUseCase,
    private val detectSceneUseCase: DetectSceneUseCase,
    private val switchLensUseCase: SwitchLensUseCase,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    // config.mode is the single source of truth for the selected mode — it's
    // what CameraEngine actually binds against, so the UI reads it directly
    // rather than tracking a second, disconnected "selected mode" here.
    val config: StateFlow<CameraConfig> = cameraRepository.config

    // Single bundled settings object, same pass-through pattern as config
    // above — HDR mode, timer, grid, JPEG quality, and the video defaults
    // all read from here now (Step 36/37), replacing what used to be
    // separate in-memory-only MutableStateFlows reset on every process
    // death. Eagerly collected (not WhileSubscribed) so the init block below
    // can apply persisted values into cameraRepository even while no UI is
    // observing this ViewModel yet.
    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    init {
        // DataStore is async — CameraConfig starts from its own hardcoded
        // defaults (CameraRepositoryImpl) until this first real emission
        // arrives, then stays synced afterward. cameraEngine.setXxx calls
        // are cheap no-ops when the value hasn't actually changed (the
        // underlying StateFlow skips re-emitting an equal CameraConfig), so
        // no extra guard is needed here to avoid redundant rebinds.
        viewModelScope.launch {
            settings.collect { s ->
                cameraRepository.setStabilizationEnabled(s.stabilizationEnabled)
                cameraRepository.setVideoQuality(s.videoQuality)
                cameraRepository.setVideoFps(s.videoFps)
                cameraRepository.setJpegQuality(s.jpegQuality)
            }
        }
    }

    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    // Durable until dismissed (design doc 01 §4.4): a failed shot used to
    // only reach logcat, so the user tapped the shutter and nothing happened.
    private val _captureError = MutableStateFlow<String?>(null)
    val captureError: StateFlow<String?> = _captureError.asStateFlow()

    fun dismissCaptureError() {
        _captureError.value = null
    }

    /**
     * Runs one capture with the shutter blocked. isCapturing is reset in
     * finally, so a cancelled or crashed capture can't leave the shutter dead.
     */
    private fun launchCapture(name: String, block: suspend () -> Unit) {
        if (_isCapturing.value) return
        _isCapturing.value = true
        viewModelScope.launch {
            try {
                val delaySeconds = settings.value.timerSeconds
                if (delaySeconds > 0) delay(delaySeconds * 1000L)
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "$name: failed", e)
                _captureError.value = CAPTURE_FAILED_MESSAGE
            } finally {
                _isCapturing.value = false
            }
        }
    }

    private val _lastCapturedPhoto = MutableStateFlow<MediaItem.Photo?>(null)
    val lastCapturedPhoto: StateFlow<MediaItem.Photo?> = _lastCapturedPhoto.asStateFlow()

    fun cyclePhotoTimer() {
        val next = when (settings.value.timerSeconds) {
            0 -> 3
            3 -> 10
            else -> 0
        }
        Log.d(TAG, "cyclePhotoTimer: -> ${next}s")
        viewModelScope.launch { settingsRepository.setTimerSeconds(next) }
    }

    fun cycleHdrMode() {
        val next = when (settings.value.hdrMode) {
            HdrMode.OFF -> HdrMode.ON
            HdrMode.ON -> HdrMode.AUTO
            HdrMode.AUTO -> HdrMode.OFF
        }
        Log.d(TAG, "cycleHdrMode: -> $next")
        viewModelScope.launch { settingsRepository.setHdrMode(next) }
    }

    fun toggleGrid() {
        val next = !settings.value.gridEnabled
        Log.d(TAG, "toggleGrid: -> $next")
        viewModelScope.launch { settingsRepository.setGridEnabled(next) }
    }

    // 1.0 = the full graduated blur computeBlurAmount produces, 0.0 = none
    // — see PortraitBokehSlider for the f-stop framing on top of this.
    private val _bokehIntensity = MutableStateFlow(1f)
    val bokehIntensity: StateFlow<Float> = _bokehIntensity.asStateFlow()

    fun setBokehIntensity(value: Float) {
        _bokehIntensity.value = value.coerceIn(0f, 1f)
    }

    // Debug-only depth-map visualization of the last portrait capture —
    // see PortraitDepthOverlay. Not a live preview (MiDaS is too expensive
    // to run per viewfinder frame).
    private val _lastPortraitDepthPreview = MutableStateFlow<Bitmap?>(null)
    val lastPortraitDepthPreview: StateFlow<Bitmap?> = _lastPortraitDepthPreview.asStateFlow()

    // Burst length for Night mode — see NightExposureBar for the "Nf" framing.
    private val _nightFrameCount = MutableStateFlow(DEFAULT_NIGHT_FRAME_COUNT)
    val nightFrameCount: StateFlow<Int> = _nightFrameCount.asStateFlow()

    fun setNightFrameCount(count: Int) {
        _nightFrameCount.value = count
    }

    // Result of running DetectSceneUseCase against the *previous* capture —
    // see that use case's docs for why this isn't live/continuous. Reset to
    // NONE once accepted or dismissed; SceneSuggestionBadge only renders
    // for the two categories with a real destination (LOW_LIGHT, PORTRAIT_SUBJECT).
    private val _detectedScene = MutableStateFlow(SceneType.NONE)
    val detectedScene: StateFlow<SceneType> = _detectedScene.asStateFlow()

    fun dismissSceneSuggestion() {
        _detectedScene.value = SceneType.NONE
    }

    fun acceptSceneSuggestion(mode: CaptureMode) {
        Log.d(TAG, "acceptSceneSuggestion: -> $mode")
        selectMode(mode)
        _detectedScene.value = SceneType.NONE
    }

    private fun detectSceneAfterCapture(uri: Uri) {
        viewModelScope.launch {
            _detectedScene.value = detectSceneUseCase(uri)
        }
    }

    fun selectMode(mode: CaptureMode) {
        Log.d(TAG, "selectMode: $mode")
        cameraRepository.setMode(mode)
    }

    fun capturePhoto(filter: BaseFilter?) {
        val hdrMode = settings.value.hdrMode
        Log.d(TAG, "capturePhoto: starting, filter=${filter?.id}, hdrMode=$hdrMode, timer=${settings.value.timerSeconds}s")
        launchCapture("capturePhoto") {
            // HDR is a 3-shot bracket + fuse (CaptureHdrUseCase) with no
            // filter pass of its own yet — combining the two would mean
            // running FilterRenderer on the fused result too, which isn't
            // wired up. Keeping them mutually exclusive for this first
            // working version rather than half-integrating that. AUTO
            // (CaptureAutoHdrUseCase) still applies the filter on its
            // fallback plain-shot path since that one IS capturePhotoUseCase.
            // HDR brackets via exposure compensation, which a locked AE ignores (all frames would come out identical).
            if (hdrMode != HdrMode.OFF) releaseLockForExposureChange()
            val result = when (hdrMode) {
                HdrMode.OFF -> capturePhotoUseCase(filter)
                HdrMode.ON -> captureHdrUseCase()
                HdrMode.AUTO -> captureAutoHdrUseCase(filter)
            }
            val photo = result.getOrThrow()
            Log.i(TAG, "capturePhoto: success, uri=${photo.uri}")
            _lastCapturedPhoto.value = photo
            detectSceneAfterCapture(photo.uri)
        }
    }

    /**
     * Separate from capturePhoto(filter) rather than folded into it as
     * another branch — Portrait's own parameter (bokeh intensity) doesn't
     * apply to Photo/HDR, and Portrait doesn't run through FilterRenderer
     * at all (segmentation + depth + blur is its own pipeline — see
     * CapturePortraitUseCase), so there's nothing shared to unify.
     */
    fun capturePortraitPhoto() {
        val intensity = _bokehIntensity.value
        Log.d(TAG, "capturePortraitPhoto: starting, bokehIntensity=$intensity, timer=${settings.value.timerSeconds}s")
        launchCapture("capturePortraitPhoto") {
            val result = capturePortraitUseCase(intensity).getOrThrow()
            Log.i(TAG, "capturePortraitPhoto: success, uri=${result.photo.uri}")
            _lastCapturedPhoto.value = result.photo
            _lastPortraitDepthPreview.value = result.depthPreview
            detectSceneAfterCapture(result.photo.uri)
        }
    }

    /** Separate from capturePhoto for the same reason as Portrait — Night's own parameter (frame count) doesn't apply anywhere else. */
    fun captureNightPhoto() {
        val frameCount = _nightFrameCount.value
        Log.d(TAG, "captureNightPhoto: starting, frames=$frameCount, timer=${settings.value.timerSeconds}s")
        launchCapture("captureNightPhoto") {
            val photo = captureNightUseCase(frameCount).getOrThrow()
            Log.i(TAG, "captureNightPhoto: success, uri=${photo.uri}")
            _lastCapturedPhoto.value = photo
            detectSceneAfterCapture(photo.uri)
        }
    }

    // Drives the lens-switch fade-to-black overlay — false while a
    // (re)open is in flight (initial open, lens flip, or a zoom crossing
    // into a different physical lens), true once frames are flowing again.
    // Matches the reference app's CameraState.initializing/ready distinction.
    // Only the latest open may set ready/failed — see CameraOpenTracker.
    private val openTracker = CameraOpenTracker()
    private val _cameraOpenState = MutableStateFlow(CameraOpenState.OPENING)
    val isCameraReady: StateFlow<Boolean> = _cameraOpenState
        .map { it == CameraOpenState.READY }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val cameraOpenFailed: StateFlow<Boolean> = _cameraOpenState
        .map { it == CameraOpenState.FAILED }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // Last startCamera arguments, so the "tap to retry" overlay can reopen
    // without Viewfinder re-running its LaunchedEffect.
    private var lastOpenArgs: Triple<SurfaceTexture, Int, Int>? = null

    // The open in flight, if any. A newer open or a pause cancels it, so
    // three quick lens crossings don't queue three full opens behind the
    // engine's lifecycle lock — only the latest one runs.
    private var openJob: Job? = null

    fun startCamera(surfaceTexture: SurfaceTexture, previewWidth: Int, previewHeight: Int) {
        lastOpenArgs = Triple(surfaceTexture, previewWidth, previewHeight)
        val generation = openTracker.begin()
        _cameraOpenState.value = openTracker.state
        openJob?.cancel()
        openJob = viewModelScope.launch {
            try {
                cameraRepository.bindPreview(surfaceTexture, previewWidth, previewHeight)
                Log.d(TAG, "startCamera: opened ok, mode=${cameraRepository.config.value.mode}")
                openTracker.succeeded(generation)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "startCamera: failed to open camera", e)
                openTracker.failed(generation)
            }
            _cameraOpenState.value = openTracker.state
        }
    }

    fun retryCamera() {
        val (texture, width, height) = lastOpenArgs ?: return
        Log.d(TAG, "retryCamera")
        startCamera(texture, width, height)
    }

    /**
     * Closes the camera device — call on the app backgrounding. Raw Camera2
     * has no CameraX-style automatic lifecycle binding, so Viewfinder's own
     * lifecycle observer calls this explicitly now. Returns at once; the close
     * (which first saves any recording) runs on the camera thread, never Main.
     */
    fun pauseCamera() {
        closeCamera()
    }

    /**
     * The TextureView's SurfaceTexture is going away. It is released only
     * after the camera has closed: releasing a surface a session still
     * targets gives HAL errors on some devices (design doc 02 §3.6).
     */
    fun releaseSurface(surfaceTexture: SurfaceTexture) {
        if (lastOpenArgs?.first === surfaceTexture) lastOpenArgs = null
        closeCamera { surfaceTexture.release() }
    }

    private fun closeCamera(afterClose: () -> Unit = {}) {
        openJob?.cancel()
        openJob = null
        openTracker.invalidate()
        _cameraOpenState.value = openTracker.state
        viewModelScope.launch(NonCancellable) {
            cameraRepository.pauseCamera()
            afterClose()
        }
    }

    init {
        // Another app (or a device error) took an open camera. Before, this
        // was dropped and the UI stayed "ready" on a frozen frame. Close
        // (saving any recording) and show "tap to retry".
        viewModelScope.launch {
            cameraRepository.disconnects.drop(1).collect {
                Log.w(TAG, "camera disconnected")
                val generation = openTracker.begin()
                openTracker.failed(generation)
                _cameraOpenState.value = openTracker.state
                openJob?.cancel()
                cameraRepository.pauseCamera()
            }
        }
    }

    fun flipCamera() {
        Log.d(TAG, "flipCamera")
        switchLensUseCase()
    }

    fun cycleFlashMode() {
        val next = when (cameraRepository.config.value.flashMode) {
            FlashMode.OFF -> FlashMode.AUTO
            FlashMode.AUTO -> FlashMode.ON
            FlashMode.ON -> FlashMode.OFF
        }
        Log.d(TAG, "cycleFlashMode: -> $next")
        cameraRepository.setFlashMode(next)
    }

    // Also written to settingsRepository, not just cameraRepository — video
    // quality/fps/stabilization are persisted settings now (Step 36), and
    // this is the same quick in-camera picker (VideoResolutionPicker /
    // VideoControlsBar) SettingsScreen's ResolutionSetting/FpsSetting/
    // StabilizationSetting edit too. Writing cameraRepository directly
    // first keeps the live session responsive instead of waiting on the
    // settings StateFlow's next emission to come back around.
    fun setVideoQuality(quality: VideoQuality) {
        Log.d(TAG, "setVideoQuality: $quality")
        cameraRepository.setVideoQuality(quality)
        viewModelScope.launch { settingsRepository.setVideoQuality(quality) }
    }

    fun setVideoFps(fps: Int) {
        Log.d(TAG, "setVideoFps: $fps")
        cameraRepository.setVideoFps(fps)
        viewModelScope.launch { settingsRepository.setVideoFps(fps) }
    }

    fun toggleStabilization() {
        val next = !cameraRepository.config.value.stabilizationEnabled
        Log.d(TAG, "toggleStabilization: -> $next")
        cameraRepository.setStabilizationEnabled(next)
        viewModelScope.launch { settingsRepository.setStabilizationEnabled(next) }
    }

    fun setExposureCompensation(value: Int) {
        Log.d(TAG, "setExposureCompensation: $value")
        releaseLockForExposureChange()
        cameraRepository.setExposureCompensation(value)
    }

    fun setZoomRatio(ratio: Float) {
        cameraRepository.setZoomRatio(ratio)
    }

    // Lock badge/ring and manual-focus slider state — see FocusUiState for
    // the transitions. Reset whenever the repository rebuilds the session
    // (init block below), since a new session never keeps a lock or manual
    // focus.
    private val focusState = MutableStateFlow(FocusUiState())
    val isFocusLocked: StateFlow<Boolean> = focusState.mapState { it.isLocked }
    val isManualFocus: StateFlow<Boolean> = focusState.mapState { it.isManual }
    val focusDistance: StateFlow<Float> = focusState.mapState { it.distance }

    init {
        viewModelScope.launch {
            cameraRepository.sessionGeneration.collect {
                focusState.update { it.onSessionRebuilt() }
            }
        }
    }

    /** Tap-to-focus. Also ends manual focus or a lock — the engine switches to one-shot AF either way. */
    fun focusAt(x: Float, y: Float) {
        Log.d(TAG, "focusAt")
        cameraRepository.focusAt(x, y)
        focusState.update { it.onTapFocus() }
    }

    /** Long-press AE/AF lock — real hardware lock (CameraEngine.lockFocusAt), not simulated. Only shown when the engine confirms it. Exact on-screen ring position is Viewfinder's own Compose-local state, same pattern as the plain tap-focus ring. */
    fun lockFocusAt(x: Float, y: Float) {
        Log.d(TAG, "lockFocusAt")
        viewModelScope.launch {
            val locked = cameraRepository.lockFocusAt(x, y)
            focusState.update { it.onLockResult(locked) }
        }
    }

    fun unlockFocus() {
        Log.d(TAG, "unlockFocus")
        cameraRepository.unlockFocus()
        focusState.update { it.onUnlock() }
    }

    /** Manual focus distance in diopters (0 = infinity, higher = closer/macro) — real hardware control (CameraEngine.setFocusDistance). */
    fun setFocusDistance(distance: Float) {
        cameraRepository.setFocusDistance(distance)
        focusState.update { it.onManualFocus(distance) }
    }

    fun disableManualFocus() {
        cameraRepository.setFocusDistance(-1f)
        focusState.update { it.onManualFocusOff() }
    }

    /** Releases an AE/AF lock before anything that changes exposure — a locked AE ignores exposure compensation. */
    private fun releaseLockForExposureChange() {
        if (!focusState.value.isLocked) return
        cameraRepository.unlockFocus()
        focusState.update { it.onExposureChange() }
    }

    private fun <T> StateFlow<FocusUiState>.mapState(select: (FocusUiState) -> T): StateFlow<T> =
        map(select).stateIn(viewModelScope, SharingStarted.Eagerly, select(value))
}
