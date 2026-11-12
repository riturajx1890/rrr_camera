package com.rrrcamera.app.data.repository

import android.graphics.SurfaceTexture
import com.rrrcamera.app.camera.RecordingEvent
import com.rrrcamera.app.camera.RecordingResult
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.Lens
import com.rrrcamera.app.data.model.SessionConfig
import kotlinx.coroutines.flow.StateFlow

interface CameraRepository {
    /** Read-only combined view for the screens — see CameraConfig. */
    val config: StateFlow<CameraConfig>

    /** What the open session must be. The camera reopens when this changes (or the surface is replaced), never otherwise. */
    val sessionConfig: StateFlow<SessionConfig>

    suspend fun bindPreview(surfaceTexture: SurfaceTexture, previewWidth: Int, previewHeight: Int)

    /**
     * Closes the camera device — call on the app backgrounding (ON_PAUSE).
     * Raw Camera2 has no CameraX-style automatic lifecycle binding, so this
     * is now explicit; see Viewfinder's lifecycle observer. An active
     * recording is stopped and saved first. Completes once the device is closed.
     */
    suspend fun pauseCamera()

    // Frames, not files (design doc 03 §3.2.1): a capture returns the HAL's
    // JPEG bytes and saves nothing, so no burst frame ever reaches MediaStore
    // and the camera is free as soon as the bytes are in. Processing and the
    // one save happen afterwards, off the camera (domain/usecase).

    /** One still, as the HAL's JPEG bytes (GPS in its EXIF only when "Save location" is on). */
    suspend fun captureFrame(): ByteArray

    /**
     * [count] stills at the same settings in one Camera2 burst. Frames that
     * failed are left out, so the list can be shorter; throws if none arrived.
     */
    suspend fun captureBurst(count: Int): List<ByteArray>

    /** Confident faces the camera sees right now; read at the shutter to decide on skin processing. */
    val facesInView: Int

    /** HDR: [under, normal, over] at ±[ev] stops, or one normal frame when no useful bracket fits. */
    suspend fun captureBracket(ev: Float): List<ByteArray>

    /**
     * One still from the phone maker's own engine for a Camera2 extension
     * (image-quality plan U-Ext). Throws when unsupported or failed — the
     * caller falls back to rrr's processing.
     */
    suspend fun captureExtensionFrame(extension: Int): ByteArray

    /** No periodic Status event the way CameraX's VideoRecordEvent had (MediaRecorder has nothing equivalent) — VideoViewModel drives its own duration ticker off [isRecording] instead. */
    suspend fun startVideoRecording(): Result<Unit>
    suspend fun stopVideoRecording(): Result<RecordingResult>

    /** The engine's own recording state — the only source of "recording" for the UI, so it can't stay stuck after a forced stop. */
    val isRecording: StateFlow<Boolean>

    /** Every finished recording, including ones stopped by backgrounding, a lens change or a disconnect. */
    val recordingResults: StateFlow<RecordingEvent?>

    /** Bumped when an open session is lost (another app took the camera, or a device error). */
    val disconnects: StateFlow<Int>

    fun setMode(mode: CaptureMode)
    fun switchLens(lens: Lens)
    fun setFlashMode(mode: FlashMode)
    // JPEG quality and the video settings have no setter here: they come
    // from SettingsRepository only (design doc 01 §4.3).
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
    suspend fun lockFocusAt(x: Float, y: Float): Boolean
    fun unlockFocus()

    /** Manual focus distance in diopters; negative reverts to continuous AF. Not wired to any UI yet (Stage 2). */
    fun setFocusDistance(distance: Float)
}
