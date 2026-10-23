package com.rrrcamera.app.data.repository

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import com.rrrcamera.app.camera.CameraEngine
import com.rrrcamera.app.camera.LensDetector
import com.rrrcamera.app.camera.RecordingEvent
import com.rrrcamera.app.camera.RecordingResult
import com.rrrcamera.app.camera.decodeUprightJpeg
import com.rrrcamera.app.camera.ZoomMath
import com.rrrcamera.app.core.utils.DeviceCameraCache
import com.rrrcamera.app.core.utils.Resolution
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.Lens
import com.rrrcamera.app.data.model.VideoQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

private const val MAX_ZOOM_RATIO = 10f

class CameraRepositoryImpl(
    private val context: Context,
    private val cameraEngine: CameraEngine,
    private val galleryRepository: GalleryRepository
) : CameraRepository {

    private val _config = MutableStateFlow(CameraConfig(resolution = Resolution(4000, 3000)))
    override val config: StateFlow<CameraConfig> = _config.asStateFlow()

    // The camera whose session is actually open right now — set only after
    // open() succeeds, cleared on pause. Differs from _config.activeCameraId
    // (the lens we WANT open) during a lens-crossing reopen.
    private var openedCameraId: String? = null

    private val _sessionGeneration = MutableStateFlow(0)
    override val sessionGeneration: StateFlow<Int> = _sessionGeneration.asStateFlow()

    override suspend fun bindPreview(surfaceTexture: SurfaceTexture, previewWidth: Int, previewHeight: Int) {
        // Seed activeCameraId from the current zoomRatio BEFORE the very
        // first open (rather than leaving it null until the user first
        // touches zoom) — see CameraConfig.activeCameraId's own doc comment
        // for why: otherwise the first zoom interaction would flip it from
        // null to a concrete id even when it resolves to the same physical
        // lens already open, which Viewfinder's LaunchedEffect would then
        // treat as a real lens change and trigger a pointless reopen.
        if (_config.value.lens != Lens.FRONT && _config.value.activeCameraId == null) {
            LensDetector.bestLensFor(_config.value.zoomRatio, DeviceCameraCache.backLenses)?.let { bestLens ->
                _config.update { it.copy(activeCameraId = bestLens.cameraId) }
            }
        }

        val cameraId = resolveCameraId()
        // open() closes the current session first — nothing is open until it returns.
        openedCameraId = null
        _sessionGeneration.update { it + 1 }
        val info = cameraEngine.open(
            cameraId = cameraId,
            mode = _config.value.mode,
            flashMode = _config.value.flashMode,
            jpegQuality = _config.value.jpegQuality,
            videoFps = _config.value.videoFps,
            stabilizationEnabled = _config.value.stabilizationEnabled,
            surfaceTexture = surfaceTexture,
            previewViewWidth = previewWidth,
            previewViewHeight = previewHeight
        )

        // Exposure compensation doesn't carry over an open() — re-apply so it
        // survives a lens/mode switch instead of silently resetting to 0.
        cameraEngine.setExposureCompensation(_config.value.exposureCompensation)

        val isFront = _config.value.lens == Lens.FRONT
        val backLenses = DeviceCameraCache.backLenses
        val zoomMin = if (isFront || backLenses.isEmpty()) 1f else backLenses.minOf { it.zoomRatio }
        val zoomMax = if (isFront) 1f else MAX_ZOOM_RATIO
        val availableRatios = if (isFront) listOf(1f) else backLenses.map { it.zoomRatio }.distinct().sorted()
        val clampedZoom = _config.value.zoomRatio.coerceIn(zoomMin, zoomMax)
        // A fresh open() resets the engine's CONTROL_ZOOM_RATIO, so re-seed it
        // relative to the lens this call actually opened (cameraId) — not
        // bestLensFor(clampedZoom), which can differ if the user dragged
        // across a lens boundary while this open was in flight.
        openedCameraId = cameraId
        val openedLensRatio = if (isFront) 1f else ZoomMath.lensRatio(cameraId, backLenses)
        cameraEngine.setZoomRatio(ZoomMath.relativeZoom(clampedZoom, openedLensRatio))

        _config.update {
            it.copy(
                zoomRatio = clampedZoom,
                zoomMinRatio = zoomMin,
                zoomMaxRatio = zoomMax,
                availableZoomRatios = availableRatios,
                sensorOrientation = info.sensorOrientation,
                previewBufferWidth = info.previewWidth,
                previewBufferHeight = info.previewHeight,
                exposureMin = info.exposureMin,
                exposureMax = info.exposureMax,
                exposureStep = info.exposureStep
            )
        }
    }

    override val isRecording: StateFlow<Boolean> = cameraEngine.isRecording
    override val recordingResults: StateFlow<RecordingEvent?> = cameraEngine.recordingResults
    override val disconnects: StateFlow<Int> = cameraEngine.disconnects

    override suspend fun pauseCamera() {
        openedCameraId = null
        _sessionGeneration.update { it + 1 }
        cameraEngine.close()
    }

    override suspend fun capturePendingPhoto(displayName: String): Result<Uri> = runCatching {
        val jpeg = cameraEngine.captureStill()
        // Decoded here on Default, not on the camera thread (doc 03 P6).
        val bitmap = withContext(Dispatchers.Default) { decodeUprightJpeg(jpeg) }
            ?: error("Could not decode captured JPEG")
        try {
            galleryRepository.createPendingPhoto(displayName, bitmap, _config.value.jpegQuality)
        } finally {
            bitmap.recycle()
        }
    }

    // Both video calls rebuild the capture session (TEMPLATE_RECORD and back),
    // dropping any AE/AF lock or manual focus — hence the generation bumps.
    override suspend fun startVideoRecording(): Result<Unit> = runCatching {
        _sessionGeneration.update { it + 1 }
        val (width, height) = _config.value.videoQuality.toDimensions()
        cameraEngine.startVideoRecording(
            width = width,
            height = height,
            fps = _config.value.videoFps,
            useH265 = true,
            stabilizationEnabled = _config.value.stabilizationEnabled,
            audioEnabled = true
        )
    }

    override suspend fun stopVideoRecording(): Result<RecordingResult> = runCatching {
        _sessionGeneration.update { it + 1 }
        cameraEngine.stopVideoRecording(_config.value.mode, _config.value.videoFps, _config.value.stabilizationEnabled)
    }

    override fun setMode(mode: CaptureMode) {
        _config.update { it.copy(mode = mode) }
    }

    override fun switchLens(lens: Lens) {
        _config.update { it.copy(lens = lens, activeCameraId = if (lens == Lens.FRONT) null else it.activeCameraId) }
    }

    override fun setFlashMode(mode: FlashMode) {
        _config.update { it.copy(flashMode = mode) }
        cameraEngine.setFlashMode(mode)
    }

    override fun setVideoQuality(quality: VideoQuality) {
        _config.update { it.copy(videoQuality = quality) }
    }

    override fun setVideoFps(fps: Int) {
        _config.update { it.copy(videoFps = fps) }
    }

    override fun setStabilizationEnabled(enabled: Boolean) {
        _config.update { it.copy(stabilizationEnabled = enabled) }
    }

    override fun setJpegQuality(value: Int) {
        _config.update { it.copy(jpegQuality = value) }
        cameraEngine.setJpegQuality(value)
    }

    override fun setExposureCompensation(value: Int) {
        _config.update { it.copy(exposureCompensation = value) }
        cameraEngine.setExposureCompensation(value)
    }

    // Picking a different physical lens as the ratio crosses into its range
    // (see LensDetector.bestLensFor) updates activeCameraId, which
    // Viewfinder's LaunchedEffect picks up to trigger a real reopen against
    // that camera id.
    //
    // The crossing check is against openedCameraId (the session that's really
    // open), not activeCameraId: activeCameraId flips to the new lens on the
    // first crossing event, so comparing against it made every later drag
    // event before the reopen look "not crossing" and sent a new-lens ratio
    // to the old session (e.g. 3.3/3 = 1.1 on the main lens). While a
    // crossing is pending nothing is sent — bindPreview re-seeds the zoom on
    // the new session.
    override fun setZoomRatio(ratio: Float) {
        val clamped = ratio.coerceIn(_config.value.zoomMinRatio, _config.value.zoomMaxRatio)
        val plan = ZoomMath.plan(
            absoluteRatio = clamped,
            lenses = DeviceCameraCache.backLenses,
            openedCameraId = openedCameraId,
            isFront = _config.value.lens == Lens.FRONT
        )
        plan.engineRatio?.let { cameraEngine.setZoomRatio(it) }
        _config.update {
            it.copy(zoomRatio = clamped, activeCameraId = plan.targetLens?.cameraId ?: it.activeCameraId)
        }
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

    private fun resolveCameraId(): String {
        if (_config.value.lens == Lens.FRONT) return frontCameraId() ?: "1"
        return _config.value.activeCameraId
            ?: LensDetector.bestLensFor(_config.value.zoomRatio, DeviceCameraCache.backLenses)?.cameraId
            ?: "0"
    }

    private fun frontCameraId(): String? {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        return manager.cameraIdList.firstOrNull { id ->
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        }
    }

    private fun VideoQuality.toDimensions(): Pair<Int, Int> = when (this) {
        VideoQuality.HD -> 1280 to 720
        VideoQuality.FHD -> 1920 to 1080
        VideoQuality.UHD -> 3840 to 2160
    }
}
