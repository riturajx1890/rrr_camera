package com.rrrcamera.app.camera

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Video bitrate for a recording (plan PLAN_VIDEO V3.1). The vivo stock
 * camera records 1080p30 as H.264 at ~17 Mbit/s (its own clips, measured
 * 2026-11-12); rrr was at 10. Anchored at 1080p30: H.264 18 Mbit/s, H.265
 * 14 (H.265 needs roughly 30–40 % less for the same quality, so this is at
 * or above stock). Larger frames need less per pixel, so the rate grows with
 * pixels^0.75 (2K ≈ ×1.5, 4K ≈ ×2.8); 60 fps gets ×1.5, not ×2, since
 * consecutive frames differ less. Pure; unit-tested in VideoBitrateTest.
 */
object VideoBitrate {
    private const val FHD_PIXELS = 1920.0 * 1080.0
    private const val H264_FHD30 = 18_000_000.0
    private const val HEVC_FHD30 = 14_000_000.0

    fun forRecording(width: Int, height: Int, fps: Int, hevc: Boolean): Int {
        val base = if (hevc) HEVC_FHD30 else H264_FHD30
        val sizeFactor = (width.toDouble() * height / FHD_PIXELS).pow(0.75)
        val fpsFactor = if (fps > 30) 1.5 else 1.0
        return (base * sizeFactor * fpsFactor).roundToInt()
    }
}
