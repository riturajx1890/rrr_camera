package com.rrrcamera.app.camera

import android.graphics.SurfaceTexture
import android.location.Location
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import kotlinx.coroutines.flow.StateFlow

/**
 * Everything above the camera needs from Camera2 (design doc 01 §4.5, problem
 * A9). CameraEngine implements it on the device; FakeCameraDevice implements
 * it in JVM tests, where it can hold, reorder and fail calls — so the
 * repository, and later the session controller (Phase 3), can be tested
 * without a phone.
 *
 * Today's shape, one-for-one with what CameraRepositoryImpl calls. The
 * generation number on every call and result (doc 01 §4.5) comes with the
 * Phase 3 controller, which is what uses it.
 */
interface CameraDevicePort {
    /** Opens [cameraId] with a preview session into [surfaceTexture]; closes whatever was open first. Returns once frames are about to flow. */
    suspend fun open(
        cameraId: String,
        mode: CaptureMode,
        flashMode: FlashMode,
        jpegQuality: Int,
        videoFps: Int,
        stabilizationEnabled: Boolean,
        surfaceTexture: SurfaceTexture,
        previewViewWidth: Int,
        previewViewHeight: Int
    ): CameraOpenInfo

    /** Stops and saves any recording, then closes the device. Never throws. */
    suspend fun close()

    /** One still from the open session, as the HAL's JPEG bytes. */
    suspend fun captureStill(): ByteArray

    /**
     * [count] stills at the same settings in one burst (Night). Times out as a
     * whole, aborts what's still in flight, and returns only once the camera
     * has finished with every request (design doc 03 §3.2.3). Failed frames
     * are left out; throws if none arrived.
     */
    suspend fun captureBurst(count: Int): List<ByteArray>

    /**
     * HDR brackets: [under, normal, over] at ±[ev] stops, or a single normal
     * frame when no useful bracket fits (design doc 03 §3.2.2). Leaves the
     * exposure as it was.
     */
    suspend fun captureBracket(ev: Float): List<ByteArray>

    /**
     * One still processed by the phone maker.s own engine for a Camera2
     * extension (e.g. EXTENSION_NIGHT), then back to the normal session in
     * [mode]. Throws when unsupported or failed — the caller falls back.
     */
    suspend fun captureExtensionStill(extension: Int, mode: CaptureMode): ByteArray

    suspend fun startVideoRecording(width: Int, height: Int, fps: Int, useH265: Boolean, stabilizationEnabled: Boolean, audioEnabled: Boolean)
    suspend fun stopVideoRecording(mode: CaptureMode, videoFps: Int, stabilizationEnabled: Boolean): RecordingResult

    /** Confident faces the camera sees right now (its own face detection); 0 if it has none. */
    val facesInView: Int

    val isRecording: StateFlow<Boolean>
    val recordingResults: StateFlow<RecordingEvent?>
    val disconnects: StateFlow<Int>

    // Controls on the open session — applied to the repeating request, no reopen.
    fun setZoomRatio(ratio: Float)
    fun setExposureCompensation(value: Int)
    fun setFlashMode(mode: FlashMode)
    fun setJpegQuality(value: Int)
    /** GPS written into the next stills' EXIF by the HAL; null = none (image-quality plan Q3.3). */
    fun setJpegLocation(location: Location?)
    fun focusAt(tapX: Float, tapY: Float)
    suspend fun lockFocusAt(tapX: Float, tapY: Float): Boolean
    fun unlockFocus()
    fun setFocusDistance(distance: Float)
}
