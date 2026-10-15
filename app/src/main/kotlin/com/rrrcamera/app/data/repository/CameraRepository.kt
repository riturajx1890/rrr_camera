package com.rrrcamera.app.data.repository

import android.graphics.SurfaceTexture
import android.net.Uri
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.Lens
import com.rrrcamera.app.data.model.VideoQuality
import kotlinx.coroutines.flow.StateFlow

interface CameraRepository {
    val config: StateFlow<CameraConfig>

    suspend fun bindPreview(surfaceTexture: SurfaceTexture, previewWidth: Int, previewHeight: Int)

    /** Closes the camera device — call on the app backgrounding (ON_PAUSE). Raw Camera2 has no CameraX-style automatic lifecycle binding, so this is now explicit; see Viewfinder's lifecycle observer. */
    fun pauseCamera()

    suspend fun capturePhoto(displayName: String): Result<Uri>

    /** No periodic Status event the way CameraX's VideoRecordEvent had (MediaRecorder has nothing equivalent) — VideoViewModel drives its own duration ticker off these two calls instead. */
    suspend fun startVideoRecording(): Result<Unit>
    suspend fun stopVideoRecording(): Result<Uri?>

    fun setMode(mode: CaptureMode)
    fun switchLens(lens: Lens)
    fun setFlashMode(mode: FlashMode)
    fun setVideoQuality(quality: VideoQuality)
    fun setVideoFps(fps: Int)
    fun setStabilizationEnabled(enabled: Boolean)
    fun setJpegQuality(value: Int)
    fun setExposureCompensation(value: Int)
    fun setZoomRatio(ratio: Float)
    /**
     * Bumped whenever the capture session is torn down or rebuilt (open,
     * pause, video start/stop). A new session starts in continuous AF with
     * AE free, so any lock / manual-focus UI must reset when this changes.
     */
    val sessionGeneration: StateFlow<Int>

    fun focusAt(x: Float, y: Float)

    /** Long-press AE/AF lock — real hardware lock, not simulated. Returns false if nothing was locked (fixed-focus camera, no open session, request failed). */
    fun lockFocusAt(x: Float, y: Float): Boolean
    fun unlockFocus()

    /** Manual focus distance in diopters; negative reverts to continuous AF. Not wired to any UI yet (Stage 2). */
    fun setFocusDistance(distance: Float)
}
