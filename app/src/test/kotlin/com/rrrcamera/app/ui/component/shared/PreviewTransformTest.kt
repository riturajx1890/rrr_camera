package com.rrrcamera.app.ui.component.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewTransformTest {

    @Test
    fun `back camera at 90 degrees needs no extra rotation`() {
        assertEquals(0f, extraPreviewRotation(90), 0f)
    }

    @Test
    fun `front camera at 270 degrees needs no extra rotation`() {
        // Regression: a 180° flip here rendered typical front cameras upside down.
        assertEquals(0f, extraPreviewRotation(270), 0f)
    }

    @Test
    fun `upside-down mounted sensor is flipped 180`() {
        assertEquals(180f, extraPreviewRotation(180), 0f)
    }

    @Test
    fun `natural orientation sensor needs no rotation`() {
        assertEquals(0f, extraPreviewRotation(0), 0f)
    }

    @Test
    fun `only 90 and 270 sensors swap the buffer shape`() {
        assertTrue(isSidewaysSensor(90))
        assertTrue(isSidewaysSensor(270))
        assertFalse(isSidewaysSensor(0))
        assertFalse(isSidewaysSensor(180))
    }

    @Test
    fun `4 by 3 preview in a 4 by 3 view is not zoomed`() {
        // Regression: the landscape-only Camera2Basic formula gave 1.33 here,
        // so every mode's preview showed only 75% of the field of view.
        assertEquals(1f, previewFillScale(1080, 1440, 1440, 1080, sideways = true), 0.0001f)
    }

    @Test
    fun `16 by 9 preview in a 16 by 9 view is not zoomed`() {
        assertEquals(1f, previewFillScale(1080, 1920, 1920, 1080, sideways = true), 0.0001f)
    }

    @Test
    fun `preview covers a taller view by cropping the sides, not more`() {
        // 4:3 content (1080x1440 upright) filling a 1080x2340 view: height decides.
        assertEquals(2340f / 1440f, previewFillScale(1080, 2340, 1440, 1080, sideways = true), 0.0001f)
    }

    @Test
    fun `preview fill scale is the same at any view size of the same aspect`() {
        val small = previewFillScale(720, 960, 1440, 1080, sideways = true)
        val large = previewFillScale(1440, 1920, 1440, 1080, sideways = true)
        assertEquals(720f / 1080f, small, 0.0001f)
        assertEquals(1440f / 1080f, large, 0.0001f)
    }

    @Test
    fun `upright sensor uses the buffer as is`() {
        assertEquals(1f, previewFillScale(1440, 1080, 1440, 1080, sideways = false), 0.0001f)
    }

    @Test
    fun `invalid sizes give no scale`() {
        assertEquals(1f, previewFillScale(0, 0, 1440, 1080, sideways = true), 0f)
    }
}
