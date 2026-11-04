package com.rrrcamera.app.camera

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

/**
 * What the newest preview frame reported about exposure (from its
 * TotalCaptureResult). [atNanos] is System.nanoTime() when it arrived.
 */
data class PreviewMeter(
    val atNanos: Long,
    val aeState: Int?,
    val aeCompensation: Int?,
    val exposureNs: Long?,
    val iso: Int?,
    val postRawBoost: Int?
)

/** One manual-exposure bracket frame (design doc 03 §3.2.2 algorithm A). */
data class ManualExposure(val exposureNs: Long, val iso: Int, val frameDurationNs: Long, val achievedEv: Float)

/**
 * The pure rules behind HDR bracketing (design doc 03 §3.2.2), unit-tested
 * in HdrBracketPlanTest. CameraEngine picks:
 *
 * - **A, manual-sensor burst** — when the camera has MANUAL_SENSOR and
 *   READ_SENSOR_SETTINGS and a fresh, settled preview meter: the brackets
 *   are exact exposure × ISO products, all three in one burst, with nothing
 *   to converge.
 * - **B, AE compensation, one at a time** — everything else: set the
 *   compensation, wait for AE to report CONVERGED at that value, then shoot.
 */
object HdrBracketPlan {
    // CaptureResult.CONTROL_AE_STATE_* (kept as plain ints so this stays JVM-testable).
    const val AE_STATE_SEARCHING = 1
    const val AE_STATE_CONVERGED = 2
    const val AE_STATE_LOCKED = 3
    const val AE_STATE_FLASH_REQUIRED = 4
    const val AE_STATE_PRECAPTURE = 5

    /** A meter older than this, or still searching, isn't trusted: wait for a newer one, then fall back to B. */
    const val METER_MAX_AGE_MS = 500L
    /** How long to wait for a settled preview meter (A) or for AE to converge on a bracket (B). */
    const val SETTLE_TIMEOUT_MS = 800L
    /** Handheld motion-blur cap for a bracket's exposure time: 1/15 s. */
    const val MOTION_CAP_NS = 66_666_667L
    /** A bracket that can't reach at least this far from the base isn't worth fusing. */
    const val MIN_USEFUL_EV = 1f

    fun meterUsable(meter: PreviewMeter?, nowNanos: Long): Boolean {
        meter ?: return false
        if (meter.exposureNs == null || meter.exposureNs <= 0L || meter.iso == null || meter.iso <= 0) return false
        if ((nowNanos - meter.atNanos) / 1_000_000 > METER_MAX_AGE_MS) return false
        return meter.aeState != AE_STATE_SEARCHING && meter.aeState != AE_STATE_PRECAPTURE
    }

    /** AE has settled on [compensation] (algorithm B's per-bracket wait). */
    fun settledAt(meter: PreviewMeter, compensation: Int): Boolean =
        meter.aeCompensation == compensation &&
            (meter.aeState == AE_STATE_CONVERGED || meter.aeState == AE_STATE_FLASH_REQUIRED || meter.aeState == AE_STATE_LOCKED)

    /**
     * The exposure for [ev] stops from the metered base: exposure time first
     * (capped for motion, but never below the base's own time), the rest from
     * ISO, all within the sensor's ranges and its longest frame duration.
     */
    fun manualExposure(
        baseNs: Long,
        baseIso: Int,
        ev: Float,
        exposureRangeNs: LongRange,
        isoRange: IntRange,
        maxFrameDurationNs: Long,
        motionCapNs: Long = MOTION_CAP_NS
    ): ManualExposure {
        val target = baseNs.toDouble() * baseIso * 2.0.pow(ev.toDouble())
        val longest = minOf(exposureRangeNs.last, maxOf(motionCapNs, baseNs), maxFrameDurationNs)
        val exposure = (target / baseIso).toLong().coerceIn(exposureRangeNs.first, maxOf(exposureRangeNs.first, longest))
        val iso = Math.round(target / exposure).toInt().coerceIn(isoRange.first, isoRange.last)
        val achieved = (ln(exposure.toDouble() * iso / (baseNs.toDouble() * baseIso)) / ln(2.0)).toFloat()
        return ManualExposure(exposure, iso, frameDurationNs = exposure.coerceAtMost(maxFrameDurationNs), achievedEv = achieved)
    }

    /**
     * [under, base, over] for ±[ev], or null when clamping leaves either
     * side less than [MIN_USEFUL_EV] away — then a single frame is taken.
     */
    fun manualBracket(
        meter: PreviewMeter,
        ev: Float,
        exposureRangeNs: LongRange,
        isoRange: IntRange,
        maxFrameDurationNs: Long
    ): List<ManualExposure>? {
        val baseNs = meter.exposureNs ?: return null
        val baseIso = meter.iso ?: return null
        val frames = listOf(-ev, 0f, ev).map { manualExposure(baseNs, baseIso, it, exposureRangeNs, isoRange, maxFrameDurationNs) }
        val (under, _, over) = frames
        return frames.takeIf { abs(under.achievedEv) >= MIN_USEFUL_EV && abs(over.achievedEv) >= MIN_USEFUL_EV }
    }
}
