package com.rrrcamera.app.camera

import com.rrrcamera.app.data.model.VideoQuality
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoOptionsTest {

    private val fhd = PixelSize(1920, 1080)
    private val qhd = PixelSize(2560, 1440)
    private val uhd = PixelSize(3840, 2160)
    private val sixty = 16_666_667L
    private val thirty = 33_333_333L

    @Test
    fun `a phone with everything gets all three resolutions at 30 and 60`() {
        val options = VideoOptions.probe(listOf(fhd, qhd, uhd), listOf(15..30, 30..30, 60..60), { sixty }, { _, _, _ -> true })
        assertEquals(mapOf(VideoQuality.FHD to listOf(30, 60), VideoQuality.QHD to listOf(30, 60), VideoQuality.UHD to listOf(30, 60)), options)
    }

    @Test
    fun `a size the camera doesn't list isn't offered`() {
        val options = VideoOptions.probe(listOf(fhd, PixelSize(1280, 720)), listOf(30..30), { thirty }, { _, _, _ -> true })
        assertEquals(setOf(VideoQuality.FHD), options.keys)
    }

    @Test
    fun `60 fps needs an AE range, a short enough frame time and the encoder`() {
        // No 60 fps AE range at all.
        assertEquals(listOf(30), VideoOptions.probe(listOf(fhd), listOf(15..30), { sixty }, { _, _, _ -> true })[VideoQuality.FHD])
        // 4K's sensor readout is too slow for 60.
        val slow4k = VideoOptions.probe(listOf(fhd, uhd), listOf(30..30, 60..60), { if (it == uhd) thirty else sixty }, { _, _, _ -> true })
        assertEquals(listOf(30), slow4k[VideoQuality.UHD])
        assertEquals(listOf(30, 60), slow4k[VideoQuality.FHD])
        // The encoder can't do 4K60.
        val enc = VideoOptions.probe(listOf(uhd), listOf(30..30, 60..60), { sixty }, { w, _, fps -> !(w == 3840 && fps == 60) })
        assertEquals(listOf(30), enc[VideoQuality.UHD])
    }

    @Test
    fun `60 fps through the high-speed session where the normal one stops at 30 (the vivo)`() {
        // vivo V2548 camera 0: normal AE ranges top out at 30; high-speed 1080p lists 30–120, 60–120, 120, 30–240, 60–240, 240.
        val vivoHighSpeed = listOf(30..120, 60..120, 120..120, 30..240, 60..240, 240..240)
        val options = VideoOptions.probe(
            listOf(fhd, qhd, uhd), listOf(8..15, 10..15, 15..15, 24..24, 8..30, 30..30), { thirty }, { _, _, _ -> true },
            highSpeedRanges = { if (it == fhd) vivoHighSpeed else emptyList() }
        )
        assertEquals(mapOf(VideoQuality.FHD to listOf(30, 60), VideoQuality.QHD to listOf(30), VideoQuality.UHD to listOf(30)), options)
    }

    @Test
    fun `the high-speed range never lets the sensor fall below the chosen rate`() {
        val vivo = listOf(30..120, 60..120, 120..120, 30..240, 60..240, 240..240)
        assertEquals(60..120, VideoOptions.highSpeedRange(60, vivo))
        assertEquals(60..60, VideoOptions.highSpeedRange(60, vivo + listOf(60..60)))
        assertEquals(null, VideoOptions.highSpeedRange(60, listOf(30..120, 120..120)))
    }

    @Test
    fun `a resolution no encoder can record at any rate is dropped`() {
        val options = VideoOptions.probe(listOf(fhd, uhd), listOf(30..30), { thirty }, { w, _, _ -> w != 3840 })
        assertEquals(setOf(VideoQuality.FHD), options.keys)
    }

    @Test
    fun `a supported choice is kept`() {
        val options = mapOf(VideoQuality.FHD to listOf(30, 60), VideoQuality.UHD to listOf(30))
        assertEquals(VideoQuality.UHD to 30, VideoOptions.effective(VideoQuality.UHD, 30, options))
        assertEquals(VideoQuality.FHD to 60, VideoOptions.effective(VideoQuality.FHD, 60, options))
    }

    @Test
    fun `an unsupported choice falls back to the closest below`() {
        val front = mapOf(VideoQuality.FHD to listOf(30))
        assertEquals(VideoQuality.FHD to 30, VideoOptions.effective(VideoQuality.UHD, 60, front))
        val no2k = mapOf(VideoQuality.FHD to listOf(30, 60), VideoQuality.UHD to listOf(30))
        assertEquals(VideoQuality.FHD to 60, VideoOptions.effective(VideoQuality.QHD, 60, no2k))
        assertEquals(VideoQuality.UHD to 30, VideoOptions.effective(VideoQuality.UHD, 60, no2k))
    }

    @Test
    fun `unknown options keep the choice`() {
        assertEquals(VideoQuality.UHD to 60, VideoOptions.effective(VideoQuality.UHD, 60, emptyMap()))
    }
}
