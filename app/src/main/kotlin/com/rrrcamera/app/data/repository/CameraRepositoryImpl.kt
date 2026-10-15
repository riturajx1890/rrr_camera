package com.rrrcamera.app.data.repository

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import com.rrrcamera.app.camera.CameraEngine
import com.rrrcamera.app.camera.LensDetector
import com.rrrcamera.app.core.utils.DeviceCameraCache
import com.rrrcamera.app.core.utils.Resolution
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.Lens
import com.rrrcamera.app.data.model.VideoQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private const val MAX_ZOOM_RATIO = 10f

class CameraRepositoryImpl(
    private val context: Context,
    private val cameraEngine: CameraEngine,
    private val galleryRepository: GalleryRepository
) : CameraRepository {

    private val _config = MutableStateFlow(CameraConfig(resolution = Resolution(4000, 3000)))
    override val config: StateFlow<CameraConfig> = _config.asStateFlow()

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
        // Same relative-vs-absolute distinction as setZoomRatio below: a
        // fresh open() resets the engine's CONTROL_ZOOM_RATIO, so it must be
        // re-seeded here too, relative to whichever physical lens this
        // bindPreview call actually opened (cameraId above) — sending the
        // raw absolute clampedZoom (e.g. 3.0) here was the second place this
        // bug lived, silently overwriting the fix in setZoomRatio the
        // instant a lens-crossing reopen (e.g. tapping the tele lens's own
        // tick) completed.
        val activeLensForZoom = if (isFront) null else LensDetector.bestLensFor(clampedZoom, backLenses)
        val activeLensRatioForOpen = activeLensForZoom?.zoomRatio ?: 1f
        cameraEngine.setZoomRatio(clampedZoom / activeLensRatioForOpen)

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

    override fun pauseCamera() {
        cameraEngine.close()
    }

    override suspend fun capturePhoto(displayName: String): Result<Uri> = runCatching {
        val bitmap = cameraEngine.captureSingleFrame()
        galleryRepository.writeNewPhoto(displayName, bitmap, _config.value.jpegQuality)
    }

    override suspend fun startVideoRecording(): Result<Unit> = runCatching {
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

    override suspend fun stopVideoRecording(): Result<Uri?> = runCatching {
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
    override fun setZoomRatio(ratio: Float) {
        val clamped = ratio.coerceIn(_config.value.zoomMinRatio, _config.value.zoomMaxRatio)
        val bestLens = if (_config.value.lens == Lens.FRONT) null else LensDetector.bestLensFor(clamped, DeviceCameraCache.backLenses)
        val isLensCrossing = bestLens != null && bestLens.cameraId != _config.value.activeCameraId
        if (!isLensCrossing) {
            // CONTROL_ZOOM_RATIO is relative to whichever physical camera is
            // actually open, not to the marketing/absolute ratio shown in the
            // UI — each physical lens already delivers its own native field of
            // view at CONTROL_ZOOM_RATIO=1.0 (e.g. the tele lens IS ~3x FoV at
            // 1.0). Sending the absolute value (e.g. 3.0) straight through
            // stacked a further 3x digital zoom on top of the tele lens's own
            // 3x optical magnification once it became active, landing around
            // 9x — dividing by the active lens's own zoomRatio here undoes
            // that double-application. Applied unconditionally here too (not
            // just on a lens crossing) for smooth continuous digital zoom
            // feedback while dragging within whichever lens is already open.
            //
            // When bestLens IS a different lens than what's currently open
            // (isLensCrossing), this call is skipped entirely — calling it
            // here would land on the OLD, soon-to-be-closed session (the
            // reopen triggered by the activeCameraId update below hasn't
            // happened yet), flashing the wrong framing for a frame or two
            // before the switch completes. bindPreview's own re-seeding
            // during that reopen already applies the correct relative zoom
            // to the newly-opened session, so there's nothing to do here in
            // that case.
            val activeLensRatio = bestLens?.zoomRatio ?: 1f
            cameraEngine.setZoomRatio(clamped / activeLensRatio)
        }
        _config.update {
            it.copy(zoomRatio = clamped, activeCameraId = bestLens?.cameraId ?: it.activeCameraId)
        }
    }

    override fun focusAt(x: Float, y: Float) {
        cameraEngine.focusAt(x, y)
    }

    override fun lockFocusAt(x: Float, y: Float) {
        cameraEngine.lockFocusAt(x, y)
    }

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
