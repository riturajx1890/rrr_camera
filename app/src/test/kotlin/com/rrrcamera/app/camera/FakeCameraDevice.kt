package com.rrrcamera.app.camera

import android.graphics.SurfaceTexture
import android.location.Location
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * JVM stand-in for CameraEngine (design doc 01 §4.5). Records every call in
 * [calls], and lets a test control timing the way a real HAL doesn't:
 * - [holdOpens]: each open() suspends until [releaseOpen] (in call order),
 *   so a test can act while an open is in flight — or release them out of order.
 * - [failNextOpen]: the next open() throws.
 * - [disconnect] / [emitRecording]: push device events, as often as wanted
 *   (a duplicated callback is just a second call).
 */
class FakeCameraDevice : CameraDevicePort {

    val calls = mutableListOf<String>()

    var holdOpens = false
    var failNextOpen: Throwable? = null
    var openInfo = CameraOpenInfo(
        sensorOrientation = 90,
        isFrontCamera = false,
        exposureMin = -40,
        exposureMax = 40,
        exposureStep = 0.1f,
        previewWidth = 1440,
        previewHeight = 1080
    )

    private val pendingOpens = mutableListOf<CompletableDeferred<Unit>>()

    /** Open calls waiting under [holdOpens]. */
    val heldOpens: Int get() = pendingOpens.count { !it.isCompleted }

    /** Lets the [index]-th held open finish (0 = oldest still waiting). */
    fun releaseOpen(index: Int = 0) {
        pendingOpens.filter { !it.isCompleted }[index].complete(Unit)
    }

    override suspend fun open(
        cameraId: String,
        mode: CaptureMode,
        flashMode: FlashMode,
        jpegQuality: Int,
        videoFps: Int,
        stabilizationEnabled: Boolean,
        surfaceTexture: SurfaceTexture,
        previewViewWidth: Int,
        previewViewHeight: Int
    ): CameraOpenInfo {
        calls += "open($cameraId,$mode)"
        if (holdOpens) CompletableDeferred<Unit>().also { pendingOpens += it }.await()
        failNextOpen?.let { failNextOpen = null; throw it }
        return openInfo.copy(isFrontCamera = cameraId == "1")
    }

    override suspend fun close() {
        calls += "close"
    }

    var stillBytes = ByteArray(0)
    override suspend fun captureStill(): ByteArray {
        calls += "captureStill"
        return stillBytes
    }

    /** Frames a burst drops (failed), by index. */
    var burstFailures = emptySet<Int>()
    override suspend fun captureBurst(count: Int): List<ByteArray> {
        calls += "burst($count)"
        val frames = (0 until count).filter { it !in burstFailures }.map { stillBytes }
        if (frames.isEmpty()) error("Burst returned no frames")
        return frames
    }

    override var facesInView = 0

    /** Frames a bracket returns: 3, or 1 when no bracket fits. */
    var bracketFrames = 3
    override suspend fun captureBracket(ev: Float): List<ByteArray> {
        calls += "bracket($ev)"
        return List(bracketFrames) { stillBytes }
    }

    var extensionFails = false
    override suspend fun captureExtensionStill(extension: Int, mode: CaptureMode): ByteArray {
        calls += "extension($extension)"
        if (extensionFails) error("extension failed")
        return stillBytes
    }

    private val _isRecording = MutableStateFlow(false)
    override val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()
    private val _recordingResults = MutableStateFlow<RecordingEvent?>(null)
    override val recordingResults: StateFlow<RecordingEvent?> = _recordingResults.asStateFlow()
    private val _disconnects = MutableStateFlow(0)
    override val disconnects: StateFlow<Int> = _disconnects.asStateFlow()

    override suspend fun startVideoRecording(width: Int, height: Int, fps: Int, useH265: Boolean, stabilizationEnabled: Boolean, audioEnabled: Boolean) {
        calls += "startVideo(${width}x$height@$fps)"
        _isRecording.value = true
    }

    override suspend fun stopVideoRecording(mode: CaptureMode, videoFps: Int, stabilizationEnabled: Boolean): RecordingResult {
        calls += "stopVideo"
        _isRecording.value = false
        return RecordingResult.Discarded("fake")
    }

    private var recordingSeq = 0L
    fun emitRecording(result: RecordingResult) {
        _recordingResults.value = RecordingEvent(++recordingSeq, result)
    }

    fun disconnect() {
        _disconnects.value += 1
    }

    override fun setZoomRatio(ratio: Float) { calls += "zoom($ratio)" }
    override fun setExposureCompensation(value: Int) { calls += "ev($value)" }
    override fun setFlashMode(mode: FlashMode) { calls += "flash($mode)" }
    override fun setJpegQuality(value: Int) { calls += "jpeg($value)" }
    override fun setJpegLocation(location: Location?) { calls += "location(${location != null})" }
    override fun focusAt(tapX: Float, tapY: Float) { calls += "focus" }
    override suspend fun lockFocusAt(tapX: Float, tapY: Float): Boolean = true.also { calls += "lock" }
    override fun unlockFocus() { calls += "unlock" }
    override fun setFocusDistance(distance: Float) { calls += "focusDistance($distance)" }
}
