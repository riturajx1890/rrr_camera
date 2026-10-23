package com.rrrcamera.app.data.model

import com.rrrcamera.app.camera.PhysicalLens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The reopen rules: the camera reopens exactly when sessionConfigFor's
 * result changes (design doc 01 §4.2). Each case here used to be a
 * hand-maintained LaunchedEffect key in Viewfinder.
 */
class SessionConfigTest {

    // The vivo test phone's layout: ultra-wide 0.6x, main 1x, tele 3x.
    private val lenses = listOf(
        PhysicalLens("2", 0.6f),
        PhysicalLens("0", 1f),
        PhysicalLens("4", 3f)
    )

    private fun config(intent: CameraIntent) = sessionConfigFor(intent, lenses, frontCameraId = "1")

    private val photo = CameraIntent()

    @Test
    fun `still-request and control settings never change the session`() {
        val base = config(photo)
        assertEquals(base, config(photo.copy(jpegQuality = 100)))
        assertEquals(base, config(photo.copy(flashMode = FlashMode.ON)))
        assertEquals(base, config(photo.copy(exposureCompensation = 12)))
        // Read when recording starts, not baked into the preview session.
        assertEquals(base, config(photo.copy(videoQuality = VideoQuality.UHD)))
    }

    @Test
    fun `video fps and stabilisation change the session only in Video`() {
        assertEquals(config(photo), config(photo.copy(videoFps = 60, stabilizationEnabled = !photo.stabilizationEnabled)))

        val video = photo.copy(mode = CaptureMode.VIDEO)
        assertNotEquals(config(video), config(video.copy(videoFps = 60)))
        assertNotEquals(config(video), config(video.copy(stabilizationEnabled = !video.stabilizationEnabled)))
    }

    @Test
    fun `photo modes share one session and Video has its own`() {
        val base = config(photo)
        assertEquals(base, config(photo.copy(mode = CaptureMode.NIGHT)))
        assertEquals(base, config(photo.copy(mode = CaptureMode.PORTRAIT)))
        assertEquals(SessionTemplate.VIDEO, config(photo.copy(mode = CaptureMode.VIDEO)).template)
    }

    @Test
    fun `zoom changes the session only when it crosses onto another lens`() {
        assertEquals("0", config(photo.copy(zoomRatio = 1f)).cameraId)
        assertEquals(config(photo.copy(zoomRatio = 1f)), config(photo.copy(zoomRatio = 2.9f)))
        assertEquals("4", config(photo.copy(zoomRatio = 3f)).cameraId)
        assertEquals("4", config(photo.copy(zoomRatio = 6f)).cameraId)
        assertEquals("2", config(photo.copy(zoomRatio = 0.6f)).cameraId)
    }

    @Test
    fun `front lens ignores zoom and uses the front camera id`() {
        val front = photo.copy(lens = Lens.FRONT)
        assertEquals("1", config(front).cameraId)
        assertEquals(config(front), config(front.copy(zoomRatio = 3f)))
        assertEquals("1", sessionConfigFor(front, lenses, frontCameraId = null).cameraId)
    }

    @Test
    fun `before lens detection finishes the back camera falls back to 0`() {
        assertEquals("0", sessionConfigFor(photo.copy(zoomRatio = 3f), emptyList(), null).cameraId)
    }
}
