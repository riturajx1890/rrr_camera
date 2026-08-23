package com.rrrcamera.app.data.repository

import android.net.Uri
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.video.VideoRecordEvent
import androidx.lifecycle.LifecycleOwner
import com.rrrcamera.app.camera.CameraEngine
import com.rrrcamera.app.camera.VideoRecorder
import com.rrrcamera.app.core.utils.Resolution
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.Lens
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update


class CameraRepositoryImpl(
    private val cameraEngine: CameraEngine,
    private val videoRecorder: VideoRecorder
) : CameraRepository {

    private val _config = MutableStateFlow(CameraConfig(resolution = Resolution(4000, 3000)))
    override val config: StateFlow<CameraConfig> = _config.asStateFlow()

    private val _availableLenses = MutableStateFlow(listOf(Lens.MAIN, Lens.FRONT))
    override val availableLenses: StateFlow<List<Lens>> = _availableLenses.asStateFlow()

    override suspend fun bindPreview(lifecycleOwner: LifecycleOwner, surfaceProvider: Preview.SurfaceProvider?) {
        cameraEngine.bindToLifecycle(
            lifecycleOwner,
            _config.value.lens,
            _config.value.mode,
            _config.value.flashMode,
            surfaceProvider
        )
    }

    override suspend fun capturePhoto(outputFileOptions: ImageCapture.OutputFileOptions): Result<Uri> =
        runCatching { cameraEngine.capturePhoto(outputFileOptions) }

    override fun startVideoRecording(displayName: String, onEvent: (VideoRecordEvent) -> Unit) {
        val videoCapture = cameraEngine.currentVideoCapture()
            ?: throw IllegalStateException("Video mode isn't bound yet")
        videoRecorder.start(videoCapture, displayName, onEvent)
    }

    override fun stopVideoRecording() {
        videoRecorder.stop()
    }

    override fun setMode(mode: CaptureMode) {
        _config.update { it.copy(mode = mode) }
    }

    override fun switchLens(lens: Lens) {
        _config.update { it.copy(lens = lens) }
    }

    override fun setFlashMode(mode: FlashMode) {
        _config.update { it.copy(flashMode = mode) }
        cameraEngine.setFlashMode(mode)
    }

    override fun setZoomRatio(ratio: Float) {
        _config.update { it.copy(zoomRatio = ratio) }
    }
}
