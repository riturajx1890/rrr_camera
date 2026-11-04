package com.rrrcamera.app.viewmodel

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrrcamera.app.camera.session.CameraSessionController
import com.rrrcamera.app.camera.session.CameraUiStatus
import com.rrrcamera.app.data.model.AppSettings
import com.rrrcamera.app.data.model.SurfaceToken
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.SessionConfig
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
import com.rrrcamera.app.domain.capture.CaptureCoordinator
import com.rrrcamera.app.domain.usecase.CaptureOutcome
import com.rrrcamera.app.domain.usecase.PendingShot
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
    private val cameraSession: CameraSessionController,
    private val captureCoordinator: CaptureCoordinator<CaptureOutcome>,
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

    /** Viewfinder reopens the camera on this (and a new surface) only — see SessionConfig. */
    val sessionConfig: StateFlow<SessionConfig> = cameraRepository.sessionConfig

    // HDR mode, timer, grid, JPEG quality and the video defaults, persisted
    // in DataStore. Read-only here: the camera repository collects the same
    // settings itself, so writing them is all a setter below does (one
    // direction, design doc 01 §4.3).
    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    // Shots run on the app-scoped CaptureCoordinator (design doc 03 §3.5):
    // the shutter is blocked only while the frames are being taken, and the
    // processing carries on in the background — and past this screen.

    /** Frames are being taken (timer included): flip, mode and gallery wait. */
    val isAcquiring: StateFlow<Boolean> = captureCoordinator.isAcquiring

    /** The shutter can take another shot now. */
    val canShoot: StateFlow<Boolean> = captureCoordinator.canShoot

    /** Shots taken but not saved yet — the thumbnail's spinner. */
    val processingCount: StateFlow<Int> = captureCoordinator.processingCount

    // Durable until dismissed (design doc 01 §4.4): a failed shot used to
    // only reach logcat, so the user tapped the shutter and nothing happened.
    val captureError: StateFlow<String?> = captureCoordinator.hasFailure
        .map { if (it) CAPTURE_FAILED_MESSAGE else null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun dismissCaptureError() = captureCoordinator.dismissFailure()

    /** The newest saved photo, for the gallery thumbnail. */
    val lastCapturedPhoto: StateFlow<MediaItem.Photo?> = captureCoordinator.lastSaved
        .map { it?.outcome?.photo }
        .stateIn(viewModelScope, SharingStarted.Eagerly, captureCoordinator.lastSaved.value?.outcome?.photo)

    /** Takes a shot: the timer, then [acquire]'s frames; the coordinator processes and saves it. */
    private fun shoot(name: String, acquire: suspend () -> PendingShot) {
        val delaySeconds = settings.value.timerSeconds
        val accepted = captureCoordinator.submit(name) {
            if (delaySeconds > 0) delay(delaySeconds * 1000L)
            val shot = acquire()
            shot::process
        }
        if (!accepted) Log.d(TAG, "$name: shutter busy, ignored")
    }

    init {
        // A photo capture keeps the session up while its frames are taken (the
        // controller gives it ≤ 2 s if the app is left). Processing needs no camera.
        viewModelScope.launch { captureCoordinator.isAcquiring.collect { cameraSession.setCaptureBusy(it) } }
        // Every saved shot: the depth preview for Portrait, and a scene suggestion.
        viewModelScope.launch {
            captureCoordinator.lastSaved.drop(1).collect { saved ->
                val outcome = saved?.outcome ?: return@collect
                outcome.depthPreview?.let { _lastPortraitDepthPreview.value = it }
                detectSceneAfterCapture(outcome.photo.uri)
            }
        }
    }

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
        shoot("photo/$hdrMode") {
            // Every path applies the filter as its last stage (applyLook), HDR included.
            // HDR brackets via exposure compensation, which a locked AE ignores (all frames would come out identical).
            if (hdrMode != HdrMode.OFF) releaseLockForExposureChange()
            when (hdrMode) {
                HdrMode.OFF -> capturePhotoUseCase.acquire(filter)
                HdrMode.ON -> captureHdrUseCase.acquire(filter)
                HdrMode.AUTO -> captureAutoHdrUseCase.acquire(filter)
            }
        }
    }

    /**
     * Separate from capturePhoto(filter) — Portrait's own parameter (bokeh
     * intensity) doesn't apply to Photo/HDR. The filter is applied over the
     * blur as the last stage (see CapturePortraitUseCase).
     */
    fun capturePortraitPhoto(filter: BaseFilter?) {
        val intensity = _bokehIntensity.value
        Log.d(TAG, "capturePortraitPhoto: starting, bokehIntensity=$intensity, filter=${filter?.id}, timer=${settings.value.timerSeconds}s")
        shoot("portrait") { capturePortraitUseCase.acquire(intensity, filter) }
    }

    /** Separate from capturePhoto for the same reason as Portrait — Night's own parameter (frame count) doesn't apply anywhere else. */
    fun captureNightPhoto(filter: BaseFilter?) {
        val frameCount = _nightFrameCount.value
        Log.d(TAG, "captureNightPhoto: starting, frames=$frameCount, filter=${filter?.id}, timer=${settings.value.timerSeconds}s")
        shoot("night") { captureNightUseCase.acquire(frameCount, filter) }
    }

    // Opening and closing belong to CameraSessionController (design doc 02);
    // the screen only reports facts to it and shows its status: black while
    // the camera (re)opens, "in use by another app", or tap to retry.
    val cameraStatus: StateFlow<CameraUiStatus> = cameraSession.status

    /** The camera screen became visible (ON_START) or not (ON_STOP / left). */
    fun setCameraVisible(visible: Boolean) = cameraSession.setVisible(visible)

    /** The preview surface, or null once destroyed. The controller releases it after the camera stops using it. */
    fun setPreviewSurface(token: SurfaceToken?) = cameraSession.setSurface(token)

    fun retryCamera() {
        Log.d(TAG, "retryCamera")
        cameraSession.retry()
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

    // Persisted settings: written to DataStore only. The camera repository
    // collects them and the live session follows one emission later (a few
    // ms) — the old extra direct write was a second path that, at cold
    // start, reopened the camera (design doc 01 §4.3, A4).
    fun setVideoQuality(quality: VideoQuality) {
        Log.d(TAG, "setVideoQuality: $quality")
        viewModelScope.launch { settingsRepository.setVideoQuality(quality) }
    }

    fun setVideoFps(fps: Int) {
        Log.d(TAG, "setVideoFps: $fps")
        viewModelScope.launch { settingsRepository.setVideoFps(fps) }
    }

    fun toggleStabilization() {
        val next = !cameraRepository.config.value.stabilizationEnabled
        Log.d(TAG, "toggleStabilization: -> $next")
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
