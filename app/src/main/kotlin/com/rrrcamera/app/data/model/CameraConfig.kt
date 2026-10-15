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

enum class VideoQuality {
    HD,
    FHD,
    UHD
}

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
    val exposureStep: Float = 1f / 3f
)
