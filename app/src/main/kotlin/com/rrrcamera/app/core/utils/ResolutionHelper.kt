package com.rrrcamera.app.core.utils

import com.rrrcamera.app.core.tuning.IspTuningConstants

data class Resolution(val width: Int, val height: Int) {
    override fun toString(): String = "${width}x$height"
}

object ResolutionHelper {

    /** Defaults straight from pref_camera_picturesize_*_key in the tuning XML. */
    fun recommendedPhotoResolution(tier: DeviceTier): Resolution = when (tier) {
        DeviceTier.HIGH -> Resolution(4000, 3000)
        DeviceTier.MID -> Resolution(3264, 2448)
        DeviceTier.LOW -> Resolution(1600, 1200)
    }

    fun recommendedVideoResolution(tier: DeviceTier): Resolution = when (tier) {
        DeviceTier.HIGH -> Resolution(3840, 2160) // 4K
        DeviceTier.MID -> Resolution(2560, 1440) // 2K
        DeviceTier.LOW -> Resolution(1920, 1080) // 1080p
    }

    fun recommendedVideoFps(tier: DeviceTier): Int = when (tier) {
        DeviceTier.HIGH -> IspTuningConstants.VIDEO_FPS_4K
        DeviceTier.MID -> 30
        DeviceTier.LOW -> 30
    }

    /** Nearest by pixel-count distance among what the sensor actually reports. */
    fun closestSupported(target: Resolution, supported: List<Resolution>): Resolution =
        supported.minByOrNull { candidate ->
            val dw = (candidate.width - target.width).toLong()
            val dh = (candidate.height - target.height).toLong()
            dw * dw + dh * dh
        } ?: target
}
