package com.rrrcamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreviewGeometryTest {

    private val sizes = listOf(
        PixelSize(1920, 1080), PixelSize(1440, 1080), PixelSize(1280, 960),
        PixelSize(1280, 720), PixelSize(1600, 1200), PixelSize(3840, 2160), PixelSize(320, 240)
    )

    @Test
    fun `video picks a 16 by 9 preview`() {
        // Regression: video used a 4:3 preview, showing more than the 16:9 clip records.
        assertEquals(PixelSize(1920, 1080), choosePreviewSize(sizes, VIDEO_PREVIEW_RATIO))
    }

    @Test
    fun `photo picks the largest 4 by 3 preview within bounds`() {
        // 1600x1200 is over the 1080 height bound; 1440x1080 beats 1280x960 on area.
        assertEquals(PixelSize(1440, 1080), choosePreviewSize(sizes, PHOTO_PREVIEW_RATIO))
    }

    @Test
    fun `oversized and tiny sizes are never picked`() {
        assertEquals(PixelSize(1280, 720), choosePreviewSize(listOf(PixelSize(3840, 2160), PixelSize(1280, 720), PixelSize(320, 180)), VIDEO_PREVIEW_RATIO))
    }

    @Test
    fun `closest aspect wins when the exact one is missing`() {
        assertEquals(PixelSize(1440, 1080), choosePreviewSize(listOf(PixelSize(1440, 1080), PixelSize(1080, 1080)), VIDEO_PREVIEW_RATIO))
    }

    @Test
    fun `no usable size gives null`() {
        assertNull(choosePreviewSize(listOf(PixelSize(320, 240)), PHOTO_PREVIEW_RATIO))
    }

    @Test
    fun `4 by 3 preview on a 4 by 3 sensor shows the whole sensor`() {
        assertEquals(NormalizedRect(0f, 0f, 1f, 1f), previewSensorCrop(4000, 3000, 1440, 1080))
    }

    @Test
    fun `16 by 9 preview on a 4 by 3 sensor is a centred band of the sensor`() {
        val crop = previewSensorCrop(4000, 3000, 1920, 1080)
        assertEquals(0f, crop.left, 0.0001f)
        assertEquals(1f, crop.width, 0.0001f)
        assertEquals(0.75f, crop.height, 0.0001f)
        assertEquals(0.125f, crop.top, 0.0001f)
    }

    @Test
    fun `square preview crops the sensor sides`() {
        val crop = previewSensorCrop(4000, 3000, 1080, 1080)
        assertEquals(0.75f, crop.width, 0.0001f)
        assertEquals(0.125f, crop.left, 0.0001f)
        assertEquals(1f, crop.height, 0.0001f)
    }
}
