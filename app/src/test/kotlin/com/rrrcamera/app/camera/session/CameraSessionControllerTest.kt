package com.rrrcamera.app.camera.session

import android.graphics.SurfaceTexture
import com.rrrcamera.app.camera.FakeCameraDevice
import com.rrrcamera.app.camera.PhysicalLens
import com.rrrcamera.app.data.model.Lens
import com.rrrcamera.app.data.model.SurfaceToken
import com.rrrcamera.app.data.repository.CameraRepositoryImpl
import com.rrrcamera.app.data.repository.FakeSettings
import com.rrrcamera.app.data.repository.unusedGallery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** The controller against the real repository and FakeCameraDevice, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class CameraSessionControllerTest {

    private val camera = FakeCameraDevice()
    private val available = MutableSharedFlow<String>(extraBufferCapacity = 8)

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class Setup(val repository: CameraRepositoryImpl, val controller: CameraSessionController)

    private fun TestScope.setup(): Setup {
        val repository = CameraRepositoryImpl(
            cameraEngine = camera,
            galleryRepository = unusedGallery(),
            settingsRepository = FakeSettings(),
            scope = backgroundScope,
            backLenses = { listOf(PhysicalLens("0", 1f)) },
            frontCameraId = { "1" },
            lensesReady = MutableStateFlow(true)
        )
        val controller = CameraSessionController(repository, backgroundScope, cameraAvailable = available)
        return Setup(repository, controller)
    }

    private fun surface() = SurfaceToken(SurfaceTexture(0), 1080, 1440)
    private fun opens() = camera.calls.count { it.startsWith("open(") }
    private fun closes() = camera.calls.count { it == "close" }

    private fun TestScope.start(controller: CameraSessionController) {
        controller.setSurface(surface())
        controller.setVisible(true)
        runCurrent()
    }

    @Test
    fun `cold start opens the camera exactly once`() = runTest {
        val (_, controller) = setup().let { it.repository to it.controller }
        start(controller)
        assertEquals(1, opens())
        assertEquals(CameraUiStatus.Ready, controller.status.value)
    }

    @Test
    fun `three lens switches during one open give two opens, ending on the last lens`() = runTest {
        val s = setup()
        camera.holdOpens = true
        start(s.controller)
        s.repository.switchLens(Lens.FRONT)
        s.repository.switchLens(Lens.MAIN)
        s.repository.switchLens(Lens.FRONT)
        runCurrent()
        camera.releaseOpen()
        runCurrent()
        camera.releaseOpen()
        runCurrent()
        assertEquals(listOf("open(0,PHOTO)", "open(1,PHOTO)"), camera.calls.filter { it.startsWith("open(") })
        assertEquals(CameraUiStatus.Ready, s.controller.status.value)
    }

    @Test
    fun `camera in use retries after 300 ms and recovers`() = runTest {
        val s = setup()
        camera.failNextOpen = CameraOpenException(CameraFailure.IN_USE, "in use")
        start(s.controller)
        assertEquals(1, opens())
        advanceTimeBy(299)
        assertEquals(1, opens())
        advanceTimeBy(2)
        runCurrent()
        assertEquals(2, opens())
        assertEquals(CameraUiStatus.Ready, s.controller.status.value)
    }

    @Test
    fun `another app taking the camera shows in use, and it comes back when the camera is free`() = runTest {
        val s = setup()
        start(s.controller)
        camera.disconnect()
        runCurrent()
        assertEquals(1, closes()) // cleaned up (a recording would be saved here)
        assertEquals(CameraUiStatus.Interrupted, s.controller.status.value)
        available.emit("0")
        runCurrent()
        assertEquals(2, opens())
        assertEquals(CameraUiStatus.Ready, s.controller.status.value)
    }

    @Test
    fun `leaving while recording stops it at once`() = runTest {
        val s = setup()
        start(s.controller)
        s.repository.startVideoRecording()
        runCurrent()
        s.controller.setVisible(false)
        runCurrent()
        assertEquals(1, closes()) // the engine saves the clip in close()
    }

    @Test
    fun `leaving mid-photo waits 2 s for the capture before closing`() = runTest {
        val s = setup()
        start(s.controller)
        s.controller.setCaptureBusy(true)
        runCurrent()
        s.controller.setVisible(false)
        runCurrent()
        advanceTimeBy(1_999)
        assertEquals(0, closes())
        advanceTimeBy(2)
        runCurrent()
        assertEquals(1, closes())
    }

    @Test
    fun `a stop and start before the close finishes reopens once`() = runTest {
        val s = setup()
        start(s.controller)
        s.controller.setVisible(false)
        s.controller.setVisible(true)
        runCurrent()
        assertEquals(1, closes())
        assertEquals(2, opens())
        assertEquals(CameraUiStatus.Ready, s.controller.status.value)
    }

    @Test
    fun `a disabled camera is not retried`() = runTest {
        val s = setup()
        camera.failNextOpen = CameraOpenException(CameraFailure.DISABLED, "policy")
        start(s.controller)
        advanceTimeBy(5_000)
        s.controller.retry()
        runCurrent()
        assertEquals(1, opens())
        assertEquals(CameraUiStatus.Failed(CameraFailure.DISABLED, canRetry = false), s.controller.status.value)
    }
}
