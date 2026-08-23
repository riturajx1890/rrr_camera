package com.rrrcamera.app.data.repository

import android.net.Uri
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.video.VideoRecordEvent
import androidx.lifecycle.LifecycleOwner
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.Lens
import kotlinx.coroutines.flow.StateFlow

interface CameraRepository {
    val config: StateFlow<CameraConfig>
    val availableLenses: StateFlow<List<Lens>>

    suspend fun bindPreview(lifecycleOwner: LifecycleOwner, surfaceProvider: Preview.SurfaceProvider?)
    suspend fun capturePhoto(outputFileOptions: ImageCapture.OutputFileOptions): Result<Uri>
    fun startVideoRecording(displayName: String, onEvent: (VideoRecordEvent) -> Unit)
    fun stopVideoRecording()
    fun setMode(mode: CaptureMode)
    fun switchLens(lens: Lens)
    fun setFlashMode(mode: FlashMode)
    fun setZoomRatio(ratio: Float)
}
