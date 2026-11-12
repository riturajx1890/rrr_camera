package com.rrrcamera.app.data.model

import com.rrrcamera.app.core.tuning.IspTuningConstants
import com.rrrcamera.app.core.utils.Resolution

enum class Lens {
    MAIN,
    WIDE,
    TELEPHOTO,
    MACRO,
    FRONT
}

enum class FlashMode {
    OFF,
    AUTO,
    ON
}

/** Recording resolutions, smallest first. Only those the open camera supports are offered (VideoOptions). */
enum class VideoQuality(val width: Int, val height: Int, val label: String) {
    FHD(1920, 1080, "1080p"),
    QHD(2560, 1440, "2K"),
    UHD(3840, 2160, "4K")
}

/**
 * Read-only combined view of [CameraIntent] + [SessionInfo] + [SessionConfig]
 * for the screens and use cases that read one object (design-review Phase
 * 2.2). Nothing writes it: CameraRepositoryImpl rebuilds it from the three
 * sources with [of]. Phase 3 moves the readers onto the sources and removes it.
 */
data class CameraConfig(
    val lens: Lens = Lens.MAIN,
    val mode: CaptureMode = CaptureMode.PHOTO,
    val resolution: Resolution,
    val videoQuality: VideoQuality = VideoQuality.FHD,
    val videoFps: Int = IspTuningConstants.AE_TARGET_FPS,
    val flashMode: FlashMode = FlashMode.OFF,
    val stabilizationEnabled: Boolean = IspTuningConstants.VIDEO_STABILIZATION_ENABLED,
    val zoomRatio: Float = 1.0f,
    /** Device-wide zoom bounds — the union across every real physical lens LensDetector found (see DeviceCameraCache.backLenses), not just whichever lens is currently bound. Refreshed on every open. */
    val zoomMinRatio: Float = 1.0f,
    val zoomMaxRatio: Float = 1.0f,
    /** Real per-device physical-lens ratios (see LensDetector) — [1.0] on a single-lens camera. */
    val availableZoomRatios: List<Float> = listOf(1.0f),
    /** Settings-driven (Step 36) — passed to IspTuning.applyToCapture at capture time. */
    val jpegQuality: Int = IspTuningConstants.JPEG_QUALITY,
    /** Which specific back-camera id (see LensDetector.PhysicalLens) zoomRatio currently resolves to — null means "not yet determined" (only true transiently at cold start, before DeviceCameraCache.warm() finishes). */
    val activeCameraId: String? = null,
    /** CameraCharacteristics.SENSOR_ORIENTATION for whichever camera is currently open — Viewfinder needs this itself now to rotate its TextureView correctly (CameraX's PreviewView used to handle this internally). */
    val sensorOrientation: Int = 90,
    /** The exact preview buffer size CameraEngine chose (sensor/landscape terms) — Viewfinder needs this to compute its TextureView's fill/crop transform matrix. */
    val previewBufferWidth: Int = 1440,
    val previewBufferHeight: Int = 1080,
    /** EV compensation "stops" — clamped to the device's actual supported range in CameraEngine. */
    val exposureCompensation: Int = 0,
    /** The bound camera's real CONTROL_AE_COMPENSATION_RANGE, from CameraOpenInfo — the vertical exposure slider uses this instead of a guessed fixed range. */
    val exposureMin: Int = -6,
    val exposureMax: Int = 6,
    /** EV per exposureCompensation index (CONTROL_AE_COMPENSATION_STEP), from CameraOpenInfo — lets the UI convert its EV-based slider range into index units. */
    val exposureStep: Float = 1f / 3f,
    /** See SessionInfo.extensions. */
    val extensions: List<String> = emptyList(),
    /** See SessionInfo.supportsManualFocus. */
    val supportsManualFocus: Boolean = false,
    /**
     * What this camera can record: frame rates per resolution (VideoOptions).
     * Empty when unknown. [videoQuality] / [videoFps] are already the
     * supported values the recording will use.
     */
    val videoOptions: Map<VideoQuality, List<Int>> = emptyMap()
) {
    companion object {
        /** Before the first open, [info] is null and the session-reported fields keep their defaults. */
        fun of(intent: CameraIntent, session: SessionConfig, info: SessionInfo?): CameraConfig {
            val base = CameraConfig(
                lens = intent.lens,
                mode = intent.mode,
                resolution = Resolution(4000, 3000),
                videoQuality = intent.videoQuality,
                videoFps = intent.videoFps,
                flashMode = intent.flashMode,
                stabilizationEnabled = intent.stabilizationEnabled,
                zoomRatio = intent.zoomRatio,
                jpegQuality = intent.jpegQuality,
                activeCameraId = session.cameraId,
                exposureCompensation = intent.exposureCompensation
            )
            return if (info == null) base else base.copy(
                zoomMinRatio = info.zoomMinRatio,
                zoomMaxRatio = info.zoomMaxRatio,
                availableZoomRatios = info.availableZoomRatios,
                sensorOrientation = info.sensorOrientation,
                previewBufferWidth = info.previewWidth,
                previewBufferHeight = info.previewHeight,
                exposureMin = info.exposureMin,
                exposureMax = info.exposureMax,
                exposureStep = info.exposureStep,
                extensions = info.extensions,
                supportsManualFocus = info.supportsManualFocus
            )
        }
    }
}
