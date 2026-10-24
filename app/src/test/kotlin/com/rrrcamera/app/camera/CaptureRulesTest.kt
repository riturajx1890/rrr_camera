package com.rrrcamera.app.camera

import com.rrrcamera.app.data.model.CaptureMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureRulesTest {

    // A typical list, including a 60 fps range photo previews must not pick.
    private val ranges = listOf(7..30, 10..30, 15..30, 20..30, 30..30, 60..60)

    @Test
    fun `photo preview tops out at 30 with a floor of 15`() {
        assertEquals(15..30, CaptureRules.previewFpsRange(ranges, CaptureMode.PHOTO, 30))
        assertEquals(15..30, CaptureRules.previewFpsRange(ranges, CaptureMode.PORTRAIT, 30))
    }

    @Test
    fun `night preview lets exposure run long`() {
        assertEquals(7..30, CaptureRules.previewFpsRange(ranges, CaptureMode.NIGHT, 30))
    }

    @Test
    fun `video locks to its frame rate`() {
        assertEquals(30..30, CaptureRules.previewFpsRange(ranges, CaptureMode.VIDEO, 30))
        assertEquals(60..60, CaptureRules.previewFpsRange(ranges, CaptureMode.VIDEO, 60))
    }

    @Test
    fun `without a range floored at 15 or lower, photo takes the lowest floor`() {
        assertEquals(20..30, CaptureRules.previewFpsRange(listOf(20..30, 30..30), CaptureMode.PHOTO, 30))
    }

    @Test
    fun `nothing advertised leaves the camera's own choice`() {
        assertNull(CaptureRules.previewFpsRange(emptyList(), CaptureMode.PHOTO, 30))
        assertNull(CaptureRules.previewFpsRange(listOf(60..60), CaptureMode.PHOTO, 30))
    }

    @Test
    fun `a rejected still size retries with at most half the pixels, 4-3 first`() {
        val sizes = listOf(PixelSize(4096, 3072), PixelSize(4000, 2250), PixelSize(2880, 2160), PixelSize(2560, 1440), PixelSize(1920, 1440))
        // 4096×3072 = 12.6 MP → budget 6.3 MP: 2880×2160 (6.2 MP, 4:3) beats 2560×1440 (16:9).
        assertEquals(PixelSize(2880, 2160), CaptureRules.fallbackStillSize(sizes, PixelSize(4096, 3072)))
        assertNull(CaptureRules.fallbackStillSize(listOf(PixelSize(640, 480)), PixelSize(640, 480)))
    }

    @Test
    fun `a HAL that already rotated the pixels is not rotated again`() {
        // Landscape sensor frame tagged 90°: turn it.
        assertEquals(90, CaptureRules.rotationToApply(90, width = 4096, height = 3072))
        // Already portrait but still tagged 90°/270°: the HAL rotated it — leave it.
        assertEquals(0, CaptureRules.rotationToApply(90, width = 3072, height = 4096))
        assertEquals(0, CaptureRules.rotationToApply(270, width = 3072, height = 4096))
        // 180° doesn't change the shape, so the tag is always trusted.
        assertEquals(180, CaptureRules.rotationToApply(180, width = 4096, height = 3072))
    }

    @Test
    fun `zero shutter lag only when the buffered frame matches the shot`() {
        assertTrue(CaptureRules.zeroShutterLag(keySupported = true, flashOff = true, msSinceExposureChange = 5_000))
        assertFalse(CaptureRules.zeroShutterLag(keySupported = false, flashOff = true, msSinceExposureChange = 5_000))
        assertFalse("flash", CaptureRules.zeroShutterLag(keySupported = true, flashOff = false, msSinceExposureChange = 5_000))
        // An HDR bracket 400 ms after its exposure change must get a fresh frame.
        assertFalse("bracket", CaptureRules.zeroShutterLag(keySupported = true, flashOff = true, msSinceExposureChange = 400))
    }
}
