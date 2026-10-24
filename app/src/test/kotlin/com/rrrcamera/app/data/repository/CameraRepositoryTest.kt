package com.rrrcamera.app.data.repository

import android.graphics.SurfaceTexture
import android.location.Location
import com.rrrcamera.app.camera.FakeCameraDevice
import com.rrrcamera.app.camera.PhysicalLens
import com.rrrcamera.app.camera.ZoomMath
import com.rrrcamera.app.data.model.AppSettings
import com.rrrcamera.app.data.model.HdrMode
import com.rrrcamera.app.data.model.SessionConfig
import com.rrrcamera.app.data.model.VideoQuality
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** CameraRepositoryImpl against FakeCameraDevice — no phone, no Camera2 (design doc 01 §4.5). */
@OptIn(ExperimentalCoroutinesApi::class)
class CameraRepositoryTest {

    private val camera = FakeCameraDevice()
    private val settings = FakeSettings()
    private val texture = SurfaceTexture(0) // inert stub on the JVM (isReturnDefaultValues)

    // vivo layout: ultra-wide 0.6x, main 1x, tele 3x.
    private var lenses = listOf(PhysicalLens("2", 0.6f), PhysicalLens("0", 1f), PhysicalLens("4", 3f))
    private val lensesReady = MutableStateFlow(true)

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.repository() = CameraRepositoryImpl(
        cameraEngine = camera,
        galleryRepository = unusedGallery(),
        settingsRepository = settings,
        scope = backgroundScope,
        backLenses = { lenses },
        frontCameraId = { "1" },
        lensesReady = lensesReady,
        location = { fix }
    )

    private val fix = Location("test") // inert stub on the JVM; only its presence matters

    @Test
    fun `the open camera's vendor extensions reach the screens`() = runTest {
        val repo = CameraRepositoryImpl(
            camera, unusedGallery(), settings, backgroundScope,
            backLenses = { lenses }, frontCameraId = { "1" }, lensesReady = lensesReady,
            extensionsFor = { id -> if (id == "0") listOf("NIGHT") else emptyList() }
        )
        repo.bindPreview(texture, 1080, 1440)
        assertEquals(listOf("NIGHT"), repo.config.value.extensions)
    }

    @Test
    fun `a failed vendor extension capture is a failure the caller can fall back from`() = runTest {
        val repo = repository()
        repo.bindPreview(texture, 1080, 1440)
        camera.extensionFails = true

        val result = repo.capturePendingExtensionPhoto("night", extension = 4)

        assertTrue(result.isFailure)
        assertTrue("extension(4)" in camera.calls)
    }

    @Test
    fun `photos carry GPS only when Save location is on`() = runTest {
        val repo = repository()
        repo.bindPreview(texture, 1080, 1440)

        repo.capturePendingPhotoPassthrough("off")
        settings.state.update { it.copy(saveLocation = true) }
        repo.capturePendingPhotoPassthrough("on")

        assertEquals(listOf("location(false)", "location(true)"), camera.calls.filter { it.startsWith("location") })
    }

    @Test
    fun `an open never changes the session config it was opened for`() = runTest {
        val repo = repository()
        val seen = mutableListOf<SessionConfig>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { repo.sessionConfig.collect { seen += it } }

        repo.bindPreview(texture, 1080, 1440)

        // The cold-start double open: the first open wrote activeCameraId back
        // into the flow that keyed the reopen. One config in, one config out.
        assertEquals(1, seen.size)
        assertEquals(listOf("open(0,PHOTO)"), camera.calls.filter { it.startsWith("open") })
        assertEquals(-40, repo.config.value.exposureMin) // what the session reported reaches the screens
    }

    @Test
    fun `settings reach the open camera without a reopen`() = runTest {
        val repo = repository()
        repo.bindPreview(texture, 1080, 1440)
        val before = repo.sessionConfig.value

        settings.state.update { it.copy(jpegQuality = 100, videoQuality = VideoQuality.UHD) }

        assertTrue("jpeg(100)" in camera.calls)
        assertEquals(100, repo.config.value.jpegQuality)
        assertEquals(VideoQuality.UHD, repo.config.value.videoQuality)
        assertEquals(before, repo.sessionConfig.value)
    }

    @Test
    fun `a zoom crossing onto another lens sends nothing to the old session`() = runTest {
        val repo = repository()
        repo.bindPreview(texture, 1080, 1440)
        camera.calls.clear()

        repo.setZoomRatio(3.3f)

        // 3.3x on the main lens would be the wrong framing; the tele reopen re-seeds it.
        assertFalse(camera.calls.any { it.startsWith("zoom") })
        assertEquals("4", repo.sessionConfig.value.cameraId)
    }

    @Test
    fun `zoom is re-seeded relative to the lens actually opened, even if the user moved on`() = runTest {
        val repo = repository()
        repo.bindPreview(texture, 1080, 1440)
        repo.setZoomRatio(3.3f) // wants the tele

        camera.holdOpens = true
        val teleOpen = async { repo.bindPreview(texture, 1080, 1440) }
        runCurrent()
        repo.setZoomRatio(2f) // dragged back onto the main range while the tele open is in flight
        camera.calls.clear()
        camera.releaseOpen()
        teleOpen.await()

        assertEquals("zoom(${ZoomMath.relativeZoom(2f, 3f)})", camera.calls.last { it.startsWith("zoom") })
        assertEquals("0", repo.sessionConfig.value.cameraId) // so the main lens reopens next
    }

    @Test
    fun `a failed open reports nothing`() = runTest {
        val repo = repository()
        camera.failNextOpen = IllegalStateException("camera in use")

        val result = runCatching { repo.bindPreview(texture, 1080, 1440) }

        assertTrue(result.isFailure)
        assertEquals(-6, repo.config.value.exposureMin) // still the pre-open default
    }

    @Test
    fun `the session config is recomputed once lens detection finishes`() = runTest {
        lenses = emptyList()
        lensesReady.value = false
        val repo = repository()
        assertEquals("0", repo.sessionConfig.value.cameraId) // fallback before detection

        lenses = listOf(PhysicalLens("2", 1f), PhysicalLens("3", 3f)) // a phone whose main camera isn't "0"
        lensesReady.value = true

        assertEquals("2", repo.sessionConfig.value.cameraId)
    }

    @Test
    fun `the fake releases held opens in any order`() = runTest {
        camera.holdOpens = true
        val first = async { camera.open("0", com.rrrcamera.app.data.model.CaptureMode.PHOTO, com.rrrcamera.app.data.model.FlashMode.OFF, 95, 30, true, texture, 1, 1) }
        val second = async { camera.open("4", com.rrrcamera.app.data.model.CaptureMode.PHOTO, com.rrrcamera.app.data.model.FlashMode.OFF, 95, 30, true, texture, 1, 1) }
        runCurrent()
        assertEquals(2, camera.heldOpens)

        camera.releaseOpen(1) // the newer open finishes first
        second.await()
        assertFalse(first.isCompleted)
        camera.releaseOpen()
        first.await()
        assertEquals(0, camera.heldOpens)
    }

    private class FakeSettings : SettingsRepository {
        val state = MutableStateFlow(AppSettings())
        override val settings = state
        override suspend fun setJpegQuality(value: Int) = state.update { it.copy(jpegQuality = value) }
        override suspend fun setStabilizationEnabled(enabled: Boolean) = state.update { it.copy(stabilizationEnabled = enabled) }
        override suspend fun setVideoQuality(quality: VideoQuality) = state.update { it.copy(videoQuality = quality) }
        override suspend fun setVideoFps(fps: Int) = state.update { it.copy(videoFps = fps) }
        override suspend fun setHdrMode(mode: HdrMode) = state.update { it.copy(hdrMode = mode) }
        override suspend fun setRawEnabled(enabled: Boolean) = state.update { it.copy(rawEnabled = enabled) }
        override suspend fun setTimerSeconds(seconds: Int) = state.update { it.copy(timerSeconds = seconds) }
        override suspend fun setGridEnabled(enabled: Boolean) = state.update { it.copy(gridEnabled = enabled) }
        override suspend fun setSaveLocation(enabled: Boolean) = state.update { it.copy(saveLocation = enabled) }
    }

    private fun unusedGallery(): GalleryRepository =
        Proxy.newProxyInstance(GalleryRepository::class.java.classLoader, arrayOf(GalleryRepository::class.java)) { _, method, _ ->
            error("gallery not used in these tests: ${method.name}")
        } as GalleryRepository
}
