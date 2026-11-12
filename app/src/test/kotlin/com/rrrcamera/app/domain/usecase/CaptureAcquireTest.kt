package com.rrrcamera.app.domain.usecase

import android.graphics.SurfaceTexture
import com.rrrcamera.app.camera.FakeCameraDevice
import com.rrrcamera.app.camera.PhysicalLens
import com.rrrcamera.app.data.repository.CameraRepositoryImpl
import com.rrrcamera.app.data.repository.FakeSettings
import com.rrrcamera.app.data.repository.unusedGallery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The "take the frames" half of every mode (design doc 03 §3.2.1). The gallery
 * here fails the test if anything touches it: taking frames must never write
 * MediaStore, so no HDR bracket or Night frame can ever appear in a gallery.
 * (The process half decodes real JPEGs, so it's checked on the phone.)
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CaptureAcquireTest {

    private val camera = FakeCameraDevice()
    private val gallery = unusedGallery()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private suspend fun TestScope.repository(extensions: List<String> = emptyList()) = CameraRepositoryImpl(
        cameraEngine = camera,
        settingsRepository = FakeSettings(),
        scope = backgroundScope,
        backLenses = { listOf(PhysicalLens("0", 1f)) },
        frontCameraId = { "1" },
        lensesReady = MutableStateFlow(true),
        extensionsFor = { extensions }
    ).also {
        it.bindPreview(SurfaceTexture(0), 1080, 1440)
        camera.calls.clear()
    }

    @Test
    fun `Night takes one burst, capped per tier, and saves nothing`() = runTest {
        val night = CaptureNightUseCase(repository(), gallery, maxFrames = 4)
        night.acquire(frameCount = 12)
        assertEquals(listOf("burst(4)"), camera.calls.filterNot { it.startsWith("location") })
    }

    @Test
    fun `Night uses the phone maker's extension when the camera has one`() = runTest {
        val night = CaptureNightUseCase(repository(listOf("NIGHT")), gallery, maxFrames = 12)
        night.acquire(frameCount = 6)
        assertEquals(listOf("extension(4)"), camera.calls)
    }

    @Test
    fun `a failed Night extension falls back to rrr's burst`() = runTest {
        camera.extensionFails = true
        val night = CaptureNightUseCase(repository(listOf("NIGHT")), gallery, maxFrames = 12)
        night.acquire(frameCount = 6)
        assertEquals(listOf("extension(4)", "burst(6)"), camera.calls.filterNot { it.startsWith("location") })
    }

    @Test
    fun `a burst that lost frames still gives the shot what arrived`() = runTest {
        camera.burstFailures = setOf(1, 4)
        val night = CaptureNightUseCase(repository(), gallery, maxFrames = 12)
        night.acquire(frameCount = 6) // no throw: 4 frames are enough to merge
        assertTrue("burst(6)" in camera.calls)
    }

    @Test
    fun `HDR asks the camera for one ±2 EV bracket and saves nothing`() = runTest {
        CaptureHdrUseCase(repository(), gallery).acquire()
        assertEquals(listOf("bracket(2.0)"), camera.calls.filterNot { it.startsWith("location") })
    }

    @Test
    fun `a scene with no useful bracket becomes a plain shot`() = runTest {
        camera.bracketFrames = 1
        CaptureHdrUseCase(repository(), gallery).acquire() // no throw with a single frame
        assertEquals(listOf("bracket(2.0)"), camera.calls.filterNot { it.startsWith("location") })
    }

    @Test
    fun `a digitally zoomed Photo takes a short burst for multi-frame zoom`() = runTest {
        val repo = repository()
        repo.setZoomRatio(2f)
        camera.calls.clear()
        CapturePhotoUseCase(repo, gallery, superResEngine = null).acquire(filter = null)
        assertEquals(listOf("burst($ZOOM_MERGE_FRAMES)"), camera.calls.filterNot { it.startsWith("location") })
    }

    @Test
    fun `Photo takes one frame and saves nothing`() = runTest {
        val repo = repository()
        CapturePhotoUseCase(repo, gallery, superResEngine = null).acquire(filter = null)
        assertEquals(listOf("captureStill"), camera.calls.filterNot { it.startsWith("location") })
    }
}
