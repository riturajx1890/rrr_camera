package com.rrrcamera.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoBitrateTest {

    private fun mbps(w: Int, h: Int, fps: Int, hevc: Boolean) = VideoBitrate.forRecording(w, h, fps, hevc) / 1_000_000.0

    @Test
    fun `1080p30 is at or above the vivo stock camera's ~17 Mbit per s H264`() {
        assertEquals(18.0, mbps(1920, 1080, 30, hevc = false), 0.01)
        assertEquals(14.0, mbps(1920, 1080, 30, hevc = true), 0.01) // ≈ 20+ Mbit/s of H.264
    }

    @Test
    fun `bigger frames and 60 fps get more, less than proportionally`() {
        val fhd = mbps(1920, 1080, 30, true)
        val qhd = mbps(2560, 1440, 30, true)
        val uhd = mbps(3840, 2160, 30, true)
        assertTrue(qhd > fhd && qhd < fhd * 1.78)
        assertTrue(uhd > qhd && uhd < fhd * 4)
        assertEquals(fhd * 1.5, mbps(1920, 1080, 60, true), 0.01)
    }

    @Test
    fun `4K H264 lands in the usual range for phone cameras`() {
        val uhd = mbps(3840, 2160, 30, hevc = false)
        assertTrue("4K H.264 = $uhd", uhd in 45.0..55.0)
    }
}
