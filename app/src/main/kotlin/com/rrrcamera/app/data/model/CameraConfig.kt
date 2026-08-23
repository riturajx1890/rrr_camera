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

data class CameraConfig(
    val lens: Lens = Lens.MAIN,
    val mode: CaptureMode = CaptureMode.PHOTO,
    val resolution: Resolution,
    val fps: Int = IspTuningConstants.AE_TARGET_FPS,
    val flashMode: FlashMode = FlashMode.OFF,
    val zoomRatio: Float = 1.0f
)
