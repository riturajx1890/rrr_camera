package com.rrrcamera.app.camera

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Exposure-compensation indices for an HDR bracket, symmetric around [base].
 *
 * [targetEv] is converted with the device's real CONTROL_AE_COMPENSATION_STEP
 * ([evPerStep]), so ±2 EV means ±2 EV on every device — the old fixed ±4
 * index steps were ±1.33 EV on a 1/3-step phone but only ±0.67 EV on a
 * 1/6-step one. If [base] ± steps doesn't fit [min]..[max], the step count
 * shrinks for BOTH brackets (an uneven bracket skews the fusion weights;
 * before, only the bracket hitting the limit got clamped).
 *
 * Returns (under, over). Equal to (base, base) only when the range leaves no
 * room at all on one side.
 */
internal fun hdrBracketSteps(base: Int, evPerStep: Float, min: Int, max: Int, targetEv: Float = 2f): Pair<Int, Int> {
    val wanted = if (evPerStep > 0f) max(1, (targetEv / evPerStep).roundToInt()) else 0
    val clampedBase = base.coerceIn(min, max)
    val room = minOf(wanted, clampedBase - min, max - clampedBase).coerceAtLeast(0)
    return (clampedBase - room) to (clampedBase + room)
}

/**
 * Largest power-of-two BitmapFactory inSampleSize that still keeps the
 * decoded image's shorter side at least [minShortSide] px. Used for the
 * AutoHDR proxy and scene detection, which only need a few hundred pixels
 * but used to decode the full 16 MP frame (~64 MB) after every shot.
 */
internal fun sampleSizeFor(width: Int, height: Int, minShortSide: Int): Int {
    if (width <= 0 || height <= 0 || minShortSide <= 0) return 1
    val shortSide = minOf(width, height)
    var sample = 1
    while (shortSide / (sample * 2) >= minShortSide) sample *= 2
    return sample
}

/**
 * SuperResEngine always outputs 1600x1200 (1.9 MP). Below 2.5x digital zoom
 * a 12 MP crop already has at least that many real pixels, so upscaling
 * could only lower the resolution (design doc 03 §3.3, P10). Gate it until
 * the native-resolution version is benchmarked.
 */
internal const val SUPER_RES_MIN_DIGITAL_ZOOM = 2.5f

internal fun superResApplies(digitalZoom: Float, minDigitalZoom: Float = SUPER_RES_MIN_DIGITAL_ZOOM): Boolean =
    digitalZoom >= minDigitalZoom
