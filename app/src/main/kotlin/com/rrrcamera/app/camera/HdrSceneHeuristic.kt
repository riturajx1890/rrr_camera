package com.rrrcamera.app.camera

import kotlin.math.roundToInt

// Deliberately conservative thresholds — false negatives (AUTO misses a
// scene that would've benefited) just mean a normal shot, same as OFF would
// give; false positives cost the user an extra bracket-and-fuse's worth of
// time for no visible gain. Erring toward fewer, more confident triggers.
private const val SHADOW_LUMA_THRESHOLD = 40
private const val HIGHLIGHT_LUMA_THRESHOLD = 215
private const val SIGNIFICANT_FRACTION = 0.12f

/**
 * Classical (no ML model) heuristic backing HdrMode.AUTO: flags a photo as
 * "would likely benefit from HDR" only when it has a real mix of both
 * deep-shadow AND blown-highlight pixels — the signature of a genuinely
 * backlit/high-contrast scene, which is specifically what exposure fusion
 * (see HdrMerge) helps with. A photo that's just uniformly under- or
 * over-exposed does NOT get flagged: a single exposure-compensation step
 * fixes that better than bracket fusion does, since fusion only helps when
 * DIFFERENT regions of the same frame need different exposures.
 *
 * Runs on an already-captured single frame rather than a live pre-shutter
 * prediction — see CaptureAutoHdrUseCase's doc comment for why (CameraEngine
 * only ever binds Preview + one of {ImageCapture, VideoCapture}, so there's
 * no second concurrent stream to analyze ahead of the shutter press without
 * violating that lower-tier-hardware constraint).
 */
object HdrSceneHeuristic {

    /** [pixels] are packed ARGB, as read via Bitmap.getPixels — any resolution, including a downscaled proxy. */
    fun looksHighDynamicRange(pixels: IntArray): Boolean {
        if (pixels.isEmpty()) return false

        var shadowCount = 0
        var highlightCount = 0
        for (pixel in pixels) {
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF
            val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b).roundToInt()
            if (luma < SHADOW_LUMA_THRESHOLD) shadowCount++
            if (luma > HIGHLIGHT_LUMA_THRESHOLD) highlightCount++
        }

        val shadowFraction = shadowCount.toFloat() / pixels.size
        val highlightFraction = highlightCount.toFloat() / pixels.size
        return shadowFraction >= SIGNIFICANT_FRACTION && highlightFraction >= SIGNIFICANT_FRACTION
    }
}
