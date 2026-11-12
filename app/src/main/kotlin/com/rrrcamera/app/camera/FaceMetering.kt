package com.rrrcamera.app.camera

import kotlin.math.abs

/** A face the camera reported, in sensor active-array coordinates. [score] is 1..100 (Camera2's Face.score). */
data class FaceBox(val left: Int, val top: Int, val right: Int, val bottom: Int, val score: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val area: Long get() = width.toLong() * height
}

/** What the preview's metering should do after a new set of faces. */
sealed interface MeteringDecision {
    /** Leave the regions as they are. */
    data object Keep : MeteringDecision
    /** Meter exposure and focus on this region (sensor coordinates). */
    data class Meter(val region: FaceBox) : MeteringDecision
    /** No face any more: back to whole-frame metering. */
    data object Clear : MeteringDecision
}

/**
 * Face metering (plan PLAN_SKIN_AND_ZOOM S1.2): exposure and focus follow
 * the largest face, so a face against a bright window isn't left dark.
 * Camera2's own face detection reports faces with every preview frame;
 * this decides when that should move the metering region — rarely, so the
 * exposure doesn't pump: only when a face appears, moves or changes size by
 * more than [MOVE_FRACTION] of itself, at most every [MIN_UPDATE_MS], and
 * only drops the face after it has been gone for [LOST_AFTER_MS] (detectors
 * miss single frames). Pure; unit-tested in FaceMeteringTest.
 */
class FaceMeteringTracker(private val arrayWidth: Int, private val arrayHeight: Int) {

    private var current: FaceBox? = null
    private var lastUpdateMs = Long.MIN_VALUE / 2
    private var lastSeenMs = Long.MIN_VALUE / 2

    /** The region currently metered on, if any. */
    val region: FaceBox? get() = current

    fun onFaces(faces: List<FaceBox>, nowMs: Long): MeteringDecision {
        val face = faces.filter { it.score >= MIN_SCORE && it.width > 0 && it.height > 0 }.maxByOrNull { it.area }
        if (face == null) {
            if (current == null || nowMs - lastSeenMs < LOST_AFTER_MS) return MeteringDecision.Keep
            current = null
            lastUpdateMs = nowMs
            return MeteringDecision.Clear
        }
        lastSeenMs = nowMs
        val region = regionFor(face)
        val previous = current
        if (previous != null && (nowMs - lastUpdateMs < MIN_UPDATE_MS || !movedEnough(previous, region))) return MeteringDecision.Keep
        current = region
        lastUpdateMs = nowMs
        return MeteringDecision.Meter(region)
    }

    /** Forget the face (the user took over metering, or the session changed). */
    fun reset() {
        current = null
    }

    /** The face enlarged by [PAD_FRACTION] on each side (forehead and chin count), clamped to the sensor. */
    private fun regionFor(face: FaceBox): FaceBox {
        val padX = (face.width * PAD_FRACTION).toInt()
        val padY = (face.height * PAD_FRACTION).toInt()
        return FaceBox(
            (face.left - padX).coerceIn(0, arrayWidth - 1),
            (face.top - padY).coerceIn(0, arrayHeight - 1),
            (face.right + padX).coerceIn(1, arrayWidth),
            (face.bottom + padY).coerceIn(1, arrayHeight),
            face.score
        )
    }

    private fun movedEnough(a: FaceBox, b: FaceBox): Boolean {
        val size = maxOf(a.width, a.height).coerceAtLeast(1)
        val shift = maxOf(abs((a.left + a.right) - (b.left + b.right)) / 2, abs((a.top + a.bottom) - (b.top + b.bottom)) / 2)
        val resize = maxOf(abs(a.width - b.width), abs(a.height - b.height))
        return shift > size * MOVE_FRACTION || resize > size * MOVE_FRACTION
    }

    companion object {
        /** Camera2 says faces scoring below 50 are low-confidence. */
        const val MIN_SCORE = 50
        const val MOVE_FRACTION = 0.15f
        const val MIN_UPDATE_MS = 300L
        const val LOST_AFTER_MS = 500L
        const val PAD_FRACTION = 0.2f
    }
}
