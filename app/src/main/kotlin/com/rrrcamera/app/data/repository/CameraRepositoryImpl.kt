package com.rrrcamera.app.data.repository

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.location.Location
import android.net.Uri
import com.rrrcamera.app.camera.CameraDevicePort
import com.rrrcamera.app.camera.PhysicalLens
import com.rrrcamera.app.camera.RecordingEvent
import com.rrrcamera.app.camera.RecordingResult
import com.rrrcamera.app.camera.decodeUprightJpeg
import com.rrrcamera.app.camera.ZoomMath
import com.rrrcamera.app.core.utils.DeviceCameraCache
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.CameraIntent
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.Lens
import com.rrrcamera.app.data.model.SessionConfig
import com.rrrcamera.app.data.model.SessionInfo
import com.rrrcamera.app.data.model.VideoQuality
import com.rrrcamera.app.data.model.sessionConfigFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_ZOOM_RATIO = 10f

/**
 * Holds the three kinds of camera state apart (design doc 01 §4.2):
 * [intent] is what the user asked for, [sessionInfo] is what the open
 * session reported, and [sessionConfig] is derived from the intent alone —
 * so nothing an open reports can trigger another open.
 *
 * All state is written on Main: the setters are called from the UI, the
 * open/close calls from viewModelScope, and the two collectors below run on
 * Main.immediate.
 */
class CameraRepositoryImpl(
    private val cameraEngine: CameraDevicePort,
    private val galleryRepository: GalleryRepository,
    settingsRepository: SettingsRepository,
    scope: CoroutineScope,
    // Device facts, from DeviceCameraCache on the phone; tests pass their own.
    private val backLenses: () -> List<PhysicalLens> = { DeviceCameraCache.backLenses },
    private val frontCameraId: () -> String? = { DeviceCameraCache.frontCameraId },
    lensesReady: StateFlow<Boolean> = DeviceCameraCache.warmed,
    // "Save location" (Q3.3): the newest recent fix, and a background refresh.
    private val location: () -> Location? = { null },
    private val refreshLocation: () -> Unit = {},
    private val extensionsFor: (String) -> List<String> = { DeviceCameraCache.cameraExtensions[it].orEmpty() }
) : CameraRepository {

    private val intent = MutableStateFlow(CameraIntent())
    private val sessionInfo = MutableStateFlow<SessionInfo?>(null)

    private val _sessionConfig = MutableStateFlow(computeSessionConfig())
    override val sessionConfig: StateFlow<SessionConfig> = _sessionConfig.asStateFlow()

    private val _config = MutableStateFlow(CameraConfig.of(intent.value, _sessionConfig.value, null))
    override val config: StateFlow<CameraConfig> = _config.asStateFlow()

    // The camera whose session is actually open right now — set only after
    // open() succeeds, cleared on pause. Differs from sessionConfig.cameraId
    // (the lens we WANT open) during a lens-crossing reopen.
    private var openedCameraId: String? = null

    private val _sessionGeneration = MutableStateFlow(0)
    override val sessionGeneration: StateFlow<Int> = _sessionGeneration.asStateFlow()

    @Volatile private var saveLocation = false

    init {
        // The lens list is empty until DeviceCameraCache.warm() finishes, which
        // can be after this repository is built; recompute once it has.
        scope.launch(Dispatchers.Main.immediate) {
            lensesReady.collect { if (it) refresh() }
        }
        // Settings flow one way (design doc 01 §4.3, problem A4): DataStore ->
        // here. ViewModels only write DataStore; they no longer also set the
        // camera, so there is one source of truth and one path.
        scope.launch(Dispatchers.Main.immediate) {
            settingsRepository.settings.collect { s ->
                cameraEngine.setJpegQuality(s.jpegQuality)
                saveLocation = s.saveLocation
                updateIntent {
                    it.copy(
                        jpegQuality = s.jpegQuality,
                        videoQuality = s.videoQuality,
                        videoFps = s.videoFps,
                        stabilizationEnabled = s.stabilizationEnabled
                    )
                }
            }
        }
    }

    private fun computeSessionConfig(): SessionConfig {
        val wanted = intent.value
        val front = if (wanted.lens == Lens.FRONT) frontCameraId() else null
        return sessionConfigFor(wanted, backLenses(), front)
    }

    private fun refresh() {
        _sessionConfig.value = computeSessionConfig()
        _config.value = CameraConfig.of(intent.value, _sessionConfig.value, sessionInfo.value)
    }

    private fun updateIntent(change: (CameraIntent) -> CameraIntent) {
        intent.update(change)
        refresh()
    }

    override suspend fun bindPreview(surfaceTexture: SurfaceTexture, previewWidth: Int, previewHeight: Int) {
        if (saveLocation) refreshLocation()
        val wanted = intent.value
        val cameraId = _sessionConfig.value.cameraId
        // open() closes the current session first — nothing is open until it returns.
        openedCameraId = null
        _sessionGeneration.update { it + 1 }
        val info = cameraEngine.open(
            cameraId = cameraId,
            mode = wanted.mode,
            flashMode = wanted.flashMode,
            jpegQuality = wanted.jpegQuality,
            videoFps = wanted.videoFps,
            stabilizationEnabled = wanted.stabilizationEnabled,
            surfaceTexture = surfaceTexture,
            previewViewWidth = previewWidth,
            previewViewHeight = previewHeight
        )

        // Exposure compensation doesn't carry over an open() — re-apply so it
        // survives a lens/mode switch instead of silently resetting to 0.
        cameraEngine.setExposureCompensation(intent.value.exposureCompensation)

        val isFront = wanted.lens == Lens.FRONT
        val lenses = backLenses()
        val zoomMin = if (isFront || lenses.isEmpty()) 1f else lenses.minOf { it.zoomRatio }
        val zoomMax = if (isFront) 1f else MAX_ZOOM_RATIO
        val availableRatios = if (isFront) listOf(1f) else lenses.map { it.zoomRatio }.distinct().sorted()
        val clampedZoom = intent.value.zoomRatio.coerceIn(zoomMin, zoomMax)
        // A fresh open() resets the engine's CONTROL_ZOOM_RATIO, so re-seed it
        // relative to the lens this call actually opened (cameraId) — not the
        // lens for the current ratio, which can differ if the user dragged
        // across a lens boundary while this open was in flight.
        openedCameraId = cameraId
        val openedLensRatio = if (isFront) 1f else ZoomMath.lensRatio(cameraId, lenses)
        cameraEngine.setZoomRatio(ZoomMath.relativeZoom(clampedZoom, openedLensRatio))

        sessionInfo.value = SessionInfo(
            cameraId = cameraId,
            isFront = isFront,
            sensorOrientation = info.sensorOrientation,
            previewWidth = info.previewWidth,
            previewHeight = info.previewHeight,
            exposureMin = info.exposureMin,
            exposureMax = info.exposureMax,
            exposureStep = info.exposureStep,
            zoomMinRatio = zoomMin,
            zoomMaxRatio = zoomMax,
            availableZoomRatios = availableRatios,
            extensions = extensionsFor(cameraId),
            supportsManualFocus = info.supportsManualFocus
        )
        updateIntent { it.copy(zoomRatio = clampedZoom) }
    }

    // The still carries GPS only when the user turned "Save location" on.
    private suspend fun captureStillTagged(): ByteArray {
        cameraEngine.setJpegLocation(if (saveLocation) location() else null)
        return cameraEngine.captureStill()
    }

    override val isRecording: StateFlow<Boolean> = cameraEngine.isRecording
    override val recordingResults: StateFlow<RecordingEvent?> = cameraEngine.recordingResults
    override val disconnects: StateFlow<Int> = cameraEngine.disconnects

    override suspend fun pauseCamera() {
        openedCameraId = null
        _sessionGeneration.update { it + 1 }
        cameraEngine.close()
    }

    override suspend fun capturePendingPhoto(displayName: String, transform: (suspend (Bitmap) -> Bitmap)?): Result<Uri> = runCatching {
        savePending(displayName, captureStillTagged(), transform)
    }

    // The vendor engine already did its processing: with no transform its
    // JPEG is saved as it is (its EXIF too). Extension sessions don't take
    // a GPS key, so "Save location" doesn't tag these.
    override suspend fun capturePendingExtensionPhoto(displayName: String, extension: Int, transform: (suspend (Bitmap) -> Bitmap)?): Result<Uri> = runCatching {
        val jpeg = cameraEngine.captureExtensionStill(extension, intent.value.mode)
        if (transform == null) galleryRepository.createPendingPhotoFromJpeg(displayName, jpeg) else savePending(displayName, jpeg, transform)
    }

    private suspend fun savePending(displayName: String, jpeg: ByteArray, transform: (suspend (Bitmap) -> Bitmap)?): Uri {
        // Decoded here on Default, not on the camera thread (doc 03 P6).
        val decoded = withContext(Dispatchers.Default) { decodeUprightJpeg(jpeg) }
            ?: error("Could not decode captured JPEG")
        var bitmap = decoded
        return try {
            if (transform != null) bitmap = transform(decoded)
            galleryRepository.createPendingPhoto(displayName, bitmap, intent.value.jpegQuality, exifSource = jpeg)
        } finally {
            bitmap.recycle()
            if (decoded !== bitmap) decoded.recycle()
        }
    }

    override suspend fun capturePendingPhotoPassthrough(displayName: String): Result<Uri> = runCatching {
        galleryRepository.createPendingPhotoFromJpeg(displayName, captureStillTagged())
    }

    // Both video calls rebuild the capture session (TEMPLATE_RECORD and back),
    // dropping any AE/AF lock or manual focus — hence the generation bumps.
    override suspend fun startVideoRecording(): Result<Unit> = runCatching {
        _sessionGeneration.update { it + 1 }
        val wanted = intent.value
        val (width, height) = wanted.videoQuality.toDimensions()
        cameraEngine.startVideoRecording(
            width = width,
            height = height,
            fps = wanted.videoFps,
            useH265 = true,
            stabilizationEnabled = wanted.stabilizationEnabled,
            audioEnabled = true
        )
    }

    override suspend fun stopVideoRecording(): Result<RecordingResult> = runCatching {
        _sessionGeneration.update { it + 1 }
        val wanted = intent.value
        cameraEngine.stopVideoRecording(wanted.mode, wanted.videoFps, wanted.stabilizationEnabled)
    }

    override fun setMode(mode: CaptureMode) {
        updateIntent { it.copy(mode = mode) }
    }

    override fun switchLens(lens: Lens) {
        updateIntent { it.copy(lens = lens) }
    }

    override fun setFlashMode(mode: FlashMode) {
        updateIntent { it.copy(flashMode = mode) }
        cameraEngine.setFlashMode(mode)
    }

    override fun setExposureCompensation(value: Int) {
        updateIntent { it.copy(exposureCompensation = value) }
        cameraEngine.setExposureCompensation(value)
    }

    // A ratio that falls on a different physical lens (LensDetector.bestLensFor)
    // changes sessionConfig.cameraId, which Viewfinder picks up as a reopen
    // against that camera.
    //
    // The crossing check is against openedCameraId (the session that's really
    // open), not the wanted lens: that flips on the first crossing event, so
    // comparing against it made every later drag event before the reopen look
    // "not crossing" and sent a new-lens ratio to the old session (e.g.
    // 3.3/3 = 1.1 on the main lens). While a crossing is pending nothing is
    // sent — bindPreview re-seeds the zoom on the new session.
    override fun setZoomRatio(ratio: Float) {
        val info = sessionInfo.value
        val clamped = ratio.coerceIn(info?.zoomMinRatio ?: 1f, info?.zoomMaxRatio ?: 1f)
        val plan = ZoomMath.plan(
            absoluteRatio = clamped,
            lenses = backLenses(),
            openedCameraId = openedCameraId,
            isFront = intent.value.lens == Lens.FRONT
        )
        plan.engineRatio?.let { cameraEngine.setZoomRatio(it) }
        updateIntent { it.copy(zoomRatio = clamped) }
    }

    override fun focusAt(x: Float, y: Float) {
        cameraEngine.focusAt(x, y)
    }

    override suspend fun lockFocusAt(x: Float, y: Float): Boolean =
        cameraEngine.lockFocusAt(x, y)

    override fun unlockFocus() {
        cameraEngine.unlockFocus()
    }

    override fun setFocusDistance(distance: Float) {
        cameraEngine.setFocusDistance(distance)
    }

    private fun VideoQuality.toDimensions(): Pair<Int, Int> = when (this) {
        VideoQuality.HD -> 1280 to 720
        VideoQuality.FHD -> 1920 to 1080
        VideoQuality.UHD -> 3840 to 2160
    }
}
