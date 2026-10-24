package com.rrrcamera.app.camera

import com.rrrcamera.app.data.model.CaptureMode

// A preview below this rate looks choppy while framing; photo modes don't
// let the HAL drop under it. Night does, so its preview stays bright.
private const val SMOOTH_PREVIEW_MIN_FPS = 15
private const val PREVIEW_MAX_FPS = 30

// After an exposure change, the frames buffered for zero shutter lag were
// taken at the OLD exposure. HDR brackets wait 400 ms per step, so a second
// covers them.
internal const val ZSL_SETTLE_MS = 1000L

/**
 * Camera2 request choices for image-quality plan Q3 (keys the vivo app sets
 * that rrr didn't). Pure — unit-tested in CaptureRulesTest.
 */
object CaptureRules {

    /**
     * Q3.4: the CONTROL_AE_TARGET_FPS_RANGE for the repeating request in
     * [mode], from the camera's advertised ranges. Video locks to its frame
     * rate (the narrowest range containing it — a fixed 30 fps, not 15–30).
     * Photo modes take the range topping out at 30 with the highest floor up
     * to 15: smooth framing, and the HAL can't drop the preview to 7 fps.
     * Night takes the lowest floor, so AE can use long exposures and the
     * preview shows the dark scene. Null when nothing fits (leave the HAL's choice).
     */
    fun previewFpsRange(available: List<IntRange>, mode: CaptureMode, videoFps: Int): IntRange? {
        if (available.isEmpty()) return null
        if (mode == CaptureMode.VIDEO) {
            return available.filter { videoFps in it }.minByOrNull { it.last - it.first }
        }
        val capped = available.filter { it.last <= PREVIEW_MAX_FPS }.ifEmpty { return null }
        val top = capped.maxOf { it.last }
        val candidates = capped.filter { it.last == top }
        return if (mode == CaptureMode.NIGHT) {
            candidates.minByOrNull { it.first }
        } else {
            candidates.filter { it.first <= SMOOTH_PREVIEW_MIN_FPS }.maxByOrNull { it.first }
                ?: candidates.minByOrNull { it.first }
        }
    }

    /**
     * Q3.1: CONTROL_ENABLE_ZSL for one still. Zero shutter lag hands back a
     * frame the camera already buffered, so it's only right when that frame
     * matches what the shot asks for: the key is supported, no flash (the
     * buffered frame wasn't lit), and no exposure change in the last
     * [ZSL_SETTLE_MS] (an HDR bracket would otherwise get the old exposure).
     */
    fun zeroShutterLag(keySupported: Boolean, flashOff: Boolean, msSinceExposureChange: Long): Boolean =
        keySupported && flashOff && msSinceExposureChange >= ZSL_SETTLE_MS
}
