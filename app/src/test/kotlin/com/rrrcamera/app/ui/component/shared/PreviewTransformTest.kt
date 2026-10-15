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
}
