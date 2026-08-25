package com.rrrcamera.app.camera

import com.rrrcamera.app.core.tuning.FilterProfile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ColorTransformTest {

    @Test
    fun `default contrastBlack with no toneCurve produces the identity curve`() {
        // contrastBlack=1.0 (default) synthesizes y=x at each of the 5 sample
        // points — no filter should ever see this since every real filter
        // either has a sourced toneCurve or a non-1.0 contrastBlack, but it's
        // the base case the synthesis formula must get right.
        val points = toneCurvePoints(FilterProfile())
        assertArrayEquals(IDENTITY_TONE_CURVE, points, 0.0001f)
    }

    @Test
    fun `mild contrastBlack synthesizes a curve fixed at the midpoint`() {
        // 0.5 is the fixed point of `contrast * x + (0.5 - 0.5*contrast)`
        // regardless of the contrast value — this is what keeps Main's look
        // anchored at middle gray.
        val points = toneCurvePoints(FilterProfile(contrastBlack = 0.85f))
        assertEquals(0.5f, points[2], 0.0001f)
    }

    @Test
    fun `real toneCurve data is used as-is, ignoring contrastBlack`() {
        val sourced = listOf(0.00f, 0.17f, 0.50f, 0.81f, 1.00f)
        val points = toneCurvePoints(FilterProfile(contrastBlack = 1.90f, toneCurve = sourced))
        assertArrayEquals(sourced.toFloatArray(), points, 0.0001f)
    }

    @Test
    fun `identity curve reproduces its input exactly at arbitrary points`() {
        // Catmull-Rom has "linear precision" — it reproduces a linear
        // function exactly when the control points are themselves collinear
        // and evenly spaced, which IDENTITY_TONE_CURVE is by construction.
        // This is what the neutral filter's exactness depends on.
        for (x in listOf(0f, 0.1f, 0.125f, 0.33f, 0.5f, 0.6f, 0.9f, 1f)) {
            assertEquals(x, evaluateToneCurve(IDENTITY_TONE_CURVE, x), 0.0001f)
        }
    }

    @Test
    fun `tone curve never overshoots outside 0 to 1`() {
        // A curve with a steep jump between control points could in
        // principle overshoot via Catmull-Rom's tangent estimate — this
        // guards the clamp that keeps output always in range.
        val steep = floatArrayOf(0f, 0.05f, 0.95f, 1f, 1f)
        for (i in 0..20) {
            val x = i / 20f
            val y = evaluateToneCurve(steep, x)
            assert(y in 0f..1f) { "y=$y out of range at x=$x" }
        }
    }

    @Test
    fun `saturation 1 returns the input unchanged`() {
        val (r, g, b) = applySaturation(0.3f, 0.6f, 0.9f, 1f)
        assertEquals(0.3f, r, 0.0001f)
        assertEquals(0.6f, g, 0.0001f)
        assertEquals(0.9f, b, 0.0001f)
    }

    @Test
    fun `zero saturation collapses pure red toward its Rec709 luminance`() {
        val (r, g, b) = applySaturation(1f, 0f, 0f, 0f)
        val expectedLuma = 0.2126f
        assertEquals(expectedLuma, r, 0.0001f)
        assertEquals(expectedLuma, g, 0.0001f)
        assertEquals(expectedLuma, b, 0.0001f)
    }
}
