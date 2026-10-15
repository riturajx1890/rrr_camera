package com.rrrcamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZoomMathTest {

    private val wide = PhysicalLens(cameraId = "2", zoomRatio = 0.6f)
    private val main = PhysicalLens(cameraId = "0", zoomRatio = 1f)
    private val tele = PhysicalLens(cameraId = "4", zoomRatio = 3f)
    private val lenses = listOf(wide, main, tele)

    @Test
    fun `zoom within the open lens is sent relative to that lens`() {
        val plan = ZoomMath.plan(2.5f, lenses, openedCameraId = main.cameraId, isFront = false)
        assertEquals(main, plan.targetLens)
        assertEquals(2.5f, plan.engineRatio!!, 0.0001f)
    }

    @Test
    fun `zoom on the tele lens is divided by the tele ratio`() {
        val plan = ZoomMath.plan(4.5f, lenses, openedCameraId = tele.cameraId, isFront = false)
        assertEquals(1.5f, plan.engineRatio!!, 0.0001f)
    }

    @Test
    fun `crossing into another lens sends nothing to the old session`() {
        val plan = ZoomMath.plan(3.1f, lenses, openedCameraId = main.cameraId, isFront = false)
        assertEquals(tele, plan.targetLens)
        assertNull(plan.engineRatio)
    }

    @Test
    fun `drag past the boundary before the reopen still sends nothing to the main session`() {
        // Regression: 2.9 -> 3.1 -> 3.3 while the main lens is still open. The
        // old logic compared against the *intended* lens (already tele after
        // 3.1), so 3.3 counted as "not crossing" and sent 3.3/3 = 1.1 to the
        // main session, jumping the preview back to ~1x.
        val opened = main.cameraId
        val steps = listOf(2.9f, 3.1f, 3.3f).map { ZoomMath.plan(it, lenses, opened, isFront = false) }
        assertEquals(2.9f, steps[0].engineRatio!!, 0.0001f)
        assertNull(steps[1].engineRatio)
        assertNull(steps[2].engineRatio)
    }

    @Test
    fun `nothing is sent when no camera is open`() {
        val plan = ZoomMath.plan(1f, lenses, openedCameraId = null, isFront = false)
        assertEquals(main, plan.targetLens)
        assertNull(plan.engineRatio)
    }

    @Test
    fun `front camera passes the ratio straight through`() {
        val plan = ZoomMath.plan(1f, lenses, openedCameraId = "1", isFront = true)
        assertNull(plan.targetLens)
        assertEquals(1f, plan.engineRatio!!, 0.0001f)
    }

    @Test
    fun `lens ratio comes from the opened lens, not the best lens for the zoom`() {
        // Regression (bindPreview): config says 3.1x but the main lens is what
        // actually opened. The divisor must be 1 (main), not 3 (tele).
        assertEquals(1f, ZoomMath.lensRatio(main.cameraId, lenses), 0f)
        assertEquals(3f, ZoomMath.lensRatio(tele.cameraId, lenses), 0f)
        assertEquals(1f, ZoomMath.lensRatio("unknown", lenses), 0f)
    }
}
