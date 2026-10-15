package com.rrrcamera.app.camera

/**
 * What a zoom change should do: [targetLens] is the physical lens that should
 * be open for this ratio, and [engineRatio] is the CONTROL_ZOOM_RATIO to send
 * to the session that is open right now — null when that session is the
 * wrong lens (a reopen is pending, so sending anything would land on a
 * session that's about to close).
 */
data class ZoomPlan(val targetLens: PhysicalLens?, val engineRatio: Float?)

/**
 * Pure zoom math, kept free of Android types so it's unit-testable.
 *
 * CONTROL_ZOOM_RATIO is relative to whichever physical camera is actually
 * open, not to the absolute ratio shown in the UI — the tele lens already IS
 * ~3x at CONTROL_ZOOM_RATIO=1.0. So every engine ratio must be divided by the
 * ratio of the lens that is OPEN, never the lens that's about to be opened.
 */
object ZoomMath {

    /** The zoom ratio of the lens with [cameraId], or 1x if it isn't a known back lens (front camera, not yet opened). */
    fun lensRatio(cameraId: String?, lenses: List<PhysicalLens>): Float =
        lenses.firstOrNull { it.cameraId == cameraId }?.zoomRatio ?: 1f

    fun relativeZoom(absoluteRatio: Float, openedLensRatio: Float): Float = absoluteRatio / openedLensRatio

    /**
     * [openedCameraId] is the camera whose session is actually open (null if
     * none is). For the front camera pass [isFront] = true: there's only one
     * lens, so the ratio goes straight through.
     */
    fun plan(
        absoluteRatio: Float,
        lenses: List<PhysicalLens>,
        openedCameraId: String?,
        isFront: Boolean
    ): ZoomPlan {
        if (isFront) return ZoomPlan(targetLens = null, engineRatio = absoluteRatio)
        val target = LensDetector.bestLensFor(absoluteRatio, lenses)
        val opened = openedCameraId ?: return ZoomPlan(target, engineRatio = null)
        if (target != null && target.cameraId != opened) return ZoomPlan(target, engineRatio = null)
        return ZoomPlan(target, relativeZoom(absoluteRatio, lensRatio(opened, lenses)))
    }
}
