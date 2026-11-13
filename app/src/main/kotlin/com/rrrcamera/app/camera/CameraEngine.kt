package com.rrrcamera.app.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraExtensionSession
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ExtensionSessionConfiguration
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import com.rrrcamera.app.core.utils.DeviceCameraCache
import android.location.Location
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.annotation.RequiresApi
import androidx.exifinterface.media.ExifInterface
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import java.io.ByteArrayInputStream
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.rrrcamera.app.camera.session.CameraFailure
import com.rrrcamera.app.camera.session.CameraOpenException
import com.rrrcamera.app.camera.session.stateCallbackFailure

private const val TAG = "CameraEngine"
private const val MAX_JPEG_PIXELS = 16_000_000L
private const val DEFAULT_PREVIEW_WIDTH = 1440
private const val DEFAULT_PREVIEW_HEIGHT = 1080
private const val MAX_ZOOM_RATIO = 10f
private const val AE_LOCK_FALLBACK_MS = 1500L

// A HAL that never calls back must not hold the lifecycle lock forever.
private const val OPEN_TIMEOUT_MS = 8_000L

// Per still frame, from submit to image. Generous: flash + long exposures
// in the dark take ~1-2 s on some phones. Before this there was no timeout,
// and a frame that never arrived left the shutter dead until restart.
private const val STILL_CAPTURE_TIMEOUT_MS = 4_000L
// A vendor Night extension merges several frames inside the HAL — seconds, not one frame.
private const val EXTENSION_CAPTURE_TIMEOUT_MS = 15_000L
// A burst times out as a whole: frames × 1.5 s + 1 s (design doc 03 §3.2.3).
private const val BURST_FRAME_TIMEOUT_MS = 1_500L
private const val BURST_EXTRA_TIMEOUT_MS = 1_000L
// After an abort, how long to wait for the HAL to report the sequence ended.
private const val BURST_QUIESCE_TIMEOUT_MS = 1_000L
// Flash precapture: wait this long for AE to enter PRECAPTURE, then to finish it.
private const val PRECAPTURE_START_TIMEOUT_MS = 300L
private const val PRECAPTURE_DONE_TIMEOUT_MS = 1_000L
// Exposure and focus follow the largest face (plan PLAN_SKIN_AND_ZOOM S1.2). False to compare without.
private const val FACE_METERING_ENABLED = true

/** What the very first frame told us about the camera that just opened — used to seed UI-facing state (rotation, exposure slider range, and the exact preview buffer size Viewfinder needs to compute its TextureView transform). */
data class CameraOpenInfo(
    val sensorOrientation: Int,
    val isFrontCamera: Boolean,
    val exposureMin: Int,
    val exposureMax: Int,
    /** CONTROL_AE_COMPENSATION_STEP as EV per compensation index — needed to convert an EV-based UI range (e.g. -2..+3 EV) into the index units CONTROL_AE_EXPOSURE_COMPENSATION actually takes. */
    val exposureStep: Float,
    val previewWidth: Int,
    val previewHeight: Int,
    /** LENS_INFO_MINIMUM_FOCUS_DISTANCE > 0: the lens can be focused by distance (fixed-focus cameras can.t). */
    val supportsManualFocus: Boolean = false
)

/** A finished recording. [seq] makes two equal results (e.g. two too-short clips) distinct for StateFlow collectors. */
data class RecordingEvent(val seq: Long, val result: RecordingResult)

/**
 * Raw Camera2 camera engine — replaces the earlier CameraX-based
 * implementation. Ported from this project's sibling Flutter app's already
 * working, device-tested Camera2 engine (same tuning values, same session
 * structure), not designed fresh, since that implementation already solved
 * real problems (OEM lens hiding — see LensDetector; manual GCam-style
 * control) through actual device iteration.
 *
 * No CameraX means no ProcessCameraProvider lifecycle binding either — the
 * caller (CameraRepositoryImpl / CameraViewModel) is responsible for calling
 * [close] when the app backgrounds and re-opening on resume; see
 * Viewfinder's lifecycle handling.
 *
 * Threading (design docs 02 §3.4, 04 §4):
 * - Every Camera2 call, callback and engine field lives on ONE long-lived
 *   camera thread. Public controls post to it; suspend calls switch to it.
 *   Before, setters ran on Main while callbacks wrote the same fields on a
 *   HandlerThread recreated (and join()ed on Main) for every open.
 * - Lifecycle calls — open, close, still capture, recording start/stop — are
 *   serialised by [lifecycleMutex], so a close can't interleave with an open
 *   or land between a frame's request and its image.
 * - Anything that tears the session down finishes an active recording first
 *   (stop, then publish on IO), so backgrounding, a lens crossing or a
 *   disconnect saves the clip instead of losing it.
 *
 * The camera thread is never quit: the engine lives as long as the
 * process-wide AppContainer that owns it (doc 04 §2).
 */
class CameraEngine(private val context: Context) : CameraDevicePort {

    init {
        // One per process (AppContainer). Info level: vivo hides Log.d, and
        // this line is how "still one engine after a recreation" is checked.
        Log.i(TAG, "engine@${Integer.toHexString(System.identityHashCode(this))} created")
    }

    private val cameraThread = HandlerThread("CameraEngine").apply { start() }
    private val cameraHandler = Handler(cameraThread.looper)
    private val cameraDispatcher = cameraHandler.asCoroutineDispatcher("camera")
    private val lifecycleMutex = Mutex()

    // ── Camera-thread state ──────────────────────────────────────────────
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var frameMatcher = FrameMatcher()
    private var previewRequestBuilder: CaptureRequest.Builder? = null
    private var previewSurface: Surface? = null
    // The texture behind previewSurface: an extension session needs its own
    // supported preview size for a moment (captureExtensionStill).
    private var previewTexture: SurfaceTexture? = null

    private var characteristics: CameraCharacteristics? = null
    private var sensorArraySize: Rect = Rect(0, 0, 4000, 3000)
    private var sensorOrientation: Int = 90
    private var isFrontCamera: Boolean = false
    private var maxAfRegions: Int = 0
    private var maxAeRegions: Int = 0
    // Face metering (plan PLAN_SKIN_AND_ZOOM S1): the camera's own face
    // detection; OFF when it has none. Camera thread only.
    private var faceDetectMode: Int = CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF
    private var faceTracker = FaceMeteringTracker(4000, 3000)
    // The repeating request is a video one (video preview or recording): it
    // keeps video tuning when flash changes rebuild it (plan PLAN_VIDEO V3.3).
    private var videoRequest = false
    private var videoStabilization = true
    // A tap, a lock or manual focus owns the metering regions; faces wait.
    private var userOwnsMetering = false

    /** Confident faces in the latest preview frame; 0 when the camera can't detect faces. */
    @Volatile override var facesInView: Int = 0
        private set
    private var supportsVendorAwb: Boolean = false
    private var chosenPreviewWidth = DEFAULT_PREVIEW_WIDTH
    private var chosenPreviewHeight = DEFAULT_PREVIEW_HEIGHT

    private var flashMode: FlashMode = FlashMode.OFF
    private var jpegQuality: Int = 97
    private var currentExposureCompensation: Int = 0
    private var currentZoomRatio: Float = 1f
    // When the exposure last changed — zero shutter lag waits out the frames
    // buffered at the old exposure (CaptureRules.zeroShutterLag).
    private var lastExposureChangeNanos = 0L
    // GPS for the still's EXIF; null unless "Save location" is on (Q3.3).
    private var jpegLocation: Location? = null

    private var afRevertRunnable: Runnable? = null

    // Touched only while holding lifecycleMutex.
    private val videoRecorder by lazy { VideoRecorder(context) }
    private var recordingSeq = 0L

    private val _isRecording = MutableStateFlow(false)
    /** True from a successful [startVideoRecording] until the clip is finalised — the only source of "recording" for the UI. */
    override val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordingResults = MutableStateFlow<RecordingEvent?>(null)
    /** Every finished recording, whoever stopped it (the user, a close, a disconnect). */
    override val recordingResults: StateFlow<RecordingEvent?> = _recordingResults.asStateFlow()

    private val _disconnects = MutableStateFlow(0)
    /** Bumped when an OPEN session is lost (another app took the camera, or a device error). */
    override val disconnects: StateFlow<Int> = _disconnects.asStateFlow()

    // Real bug this fixes, found via on-device logcat: Compose's Viewfinder
    // re-runs its camera-open LaunchedEffect whenever CameraConfig changes,
    // and bindPreview's own activeCameraId seeding step (see
    // CameraRepositoryImpl) mutates that same config from INSIDE the effect
    // it's part of — so Compose cancels and restarts the effect practically
    // immediately after an open() call begins. Cancelling the coroutine
    // doesn't stop the camera HAL's already-in-flight async callbacks
    // (onOpened / onConfigured aren't coroutine-aware), so without a guard
    // the SUPERSEDED open's late callback would mutate cameraDevice/
    // captureSession out from under the NEWER open, and vice versa — either
    // order reliably threw "CameraDevice was already closed" on-device,
    // confirmed via logcat. Every async callback below checks its own
    // captured generation against the current one and self-closes instead of
    // touching shared state if it's stale.
    private val openGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    // Identifies the current pending AE lock (see lockFocusAt). Bumped by
    // anything that should cancel it — unlock, a new tap, manual focus,
    // close — so a late AF-locked callback can't re-lock exposure after.
    private val aeLockToken = java.util.concurrent.atomic.AtomicInteger(0)

    /** Runs [block] on the camera thread, after anything already queued there. */
    private inline fun onCamera(crossinline block: () -> Unit) {
        cameraHandler.post { block() }
    }

    /**
     * Opens [cameraId] and starts the preview session on [surfaceTexture].
     * Only resumes once the repeating preview request has actually started
     * (not just once CameraDevice.open() succeeded) — a caller awaiting this
     * can safely assume frames are about to arrive.
     */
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
    ): CameraOpenInfo = lifecycleMutex.withLock {
        finishRecordingLocked()
        withContext(cameraDispatcher) {
            try {
                withTimeoutOrNull(OPEN_TIMEOUT_MS) {
                    openOnCameraThread(cameraId, mode, flashMode, jpegQuality, videoFps, stabilizationEnabled, surfaceTexture)
                } ?: throw CameraOpenException(CameraFailure.DEVICE, "Camera open timed out")
            } catch (e: Throwable) {
                // Cancelled, timed out or failed: nothing half-open may survive.
                closeInternal()
                throw e
            }
        }
    }

    private suspend fun openOnCameraThread(
        cameraId: String,
        mode: CaptureMode,
        flashMode: FlashMode,
        jpegQuality: Int,
        videoFps: Int,
        stabilizationEnabled: Boolean,
        surfaceTexture: SurfaceTexture
    ): CameraOpenInfo = suspendCancellableCoroutine { continuation ->
        closeInternal()
        val myGeneration = openGeneration.incrementAndGet()

        this.flashMode = flashMode
        this.jpegQuality = jpegQuality
        currentExposureCompensation = 0
        currentZoomRatio = 1f

        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

        try {
            val chars = manager.getCameraCharacteristics(cameraId)
            characteristics = chars

            val awbModes = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
            supportsVendorAwb = awbModes?.any { it.toInt() == 20 } ?: false

            sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            isFrontCamera = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            sensorArraySize = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: Rect(0, 0, 4000, 3000)
            maxAfRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
            maxAeRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
            faceDetectMode = FACE_METERING_ENABLED.let { enabled ->
                val modes = chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)?.toSet().orEmpty()
                when {
                    !enabled || maxAeRegions == 0 -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF
                    CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL in modes -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL
                    CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE in modes -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE
                    else -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF
                }
            }
            faceTracker = FaceMeteringTracker(sensorArraySize.width(), sensorArraySize.height())
            userOwnsMetering = false
            facesInView = 0

            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)

            // Preview size closest to the mode's aspect (4:3 stills, 16:9
            // video — what's recorded) among device-supported SurfaceTexture
            // sizes — using an actually-supported size (not a hardcoded
            // fallback) avoids Camera2 silently cropping to fit.
            val targetRatio = if (mode == CaptureMode.VIDEO) VIDEO_PREVIEW_RATIO else PHOTO_PREVIEW_RATIO
            val chosenPreview = choosePreviewSize(
                (map?.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()).map { PixelSize(it.width, it.height) },
                targetRatio
            ) ?: PixelSize(DEFAULT_PREVIEW_WIDTH, DEFAULT_PREVIEW_HEIGHT)
            chosenPreviewWidth = chosenPreview.width
            chosenPreviewHeight = chosenPreview.height

            // Largest 4:3 JPEG size up to a sane pixel cap.
            val allJpegSizes = map?.getOutputSizes(ImageFormat.JPEG) ?: emptyArray()
            val jpegSize = allJpegSizes
                .filter { it.width.toLong() * it.height <= MAX_JPEG_PIXELS }
                .filter { val r = it.width.toFloat() / it.height; r in 1.20f..1.45f }
                .maxByOrNull { it.width.toLong() * it.height }
                ?: allJpegSizes.filter { it.width.toLong() * it.height <= MAX_JPEG_PIXELS }.maxByOrNull { it.width.toLong() * it.height }
                ?: Size(3264, 2448)

            val reader = createStillReader(PixelSize(jpegSize.width, jpegSize.height))
            val fallbackSize = CaptureRules.fallbackStillSize(
                allJpegSizes.map { PixelSize(it.width, it.height) }, PixelSize(jpegSize.width, jpegSize.height)
            )

            surfaceTexture.setDefaultBufferSize(chosenPreviewWidth, chosenPreviewHeight)
            previewTexture = surfaceTexture
            val surface = Surface(surfaceTexture).also { previewSurface = it }

            Log.d(
                TAG,
                "open($cameraId) ${sensorOrientation}° front=$isFrontCamera " +
                    "preview=${chosenPreviewWidth}x${chosenPreviewHeight} jpeg=${jpegSize.width}x${jpegSize.height}"
            )

            // MainActivity only shows the camera once CAMERA is granted, but it
            // can be revoked from Settings while the app is running.
            if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                continuation.resumeWith(Result.failure(SecurityException("Camera permission not granted")))
                return@suspendCancellableCoroutine
            }
            manager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (myGeneration != openGeneration.get()) {
                            camera.close()
                            return
                        }
                        cameraDevice = camera
                        val finish = { result: Result<CameraOpenInfo> ->
                            val error = result.exceptionOrNull()
                            val typed = if (error is SessionConfigurationException) {
                                Result.failure(CameraOpenException(CameraFailure.CONFIGURE, error.message ?: "configure failed", error))
                            } else result
                            if (continuation.isActive) continuation.resumeWith(typed)
                        }
                        beginPreviewSession(camera, surface, reader, mode, videoFps, stabilizationEnabled, myGeneration) { result ->
                            // U-Frag.2: a HAL that can't run this JPEG size next to the
                            // preview rejects the session; retry once with a smaller still.
                            val retrySize = fallbackSize
                            if (result.isFailure && result.exceptionOrNull() is SessionConfigurationException &&
                                retrySize != null && myGeneration == openGeneration.get()
                            ) {
                                Log.w(TAG, "session rejected with ${reader.width}x${reader.height} stills; retrying with ${retrySize.width}x${retrySize.height}")
                                runCatching { reader.close() }
                                val smaller = createStillReader(retrySize)
                                beginPreviewSession(camera, surface, smaller, mode, videoFps, stabilizationEnabled, myGeneration, finish)
                            } else {
                                finish(result)
                            }
                        }
                    }

                    // Typed, so the session controller can tell "another app has it" from a fault.
                    override fun onDisconnected(camera: CameraDevice) {
                        onDeviceLost(camera, myGeneration, CameraOpenException(CameraFailure.IN_USE, "Camera disconnected"))
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        onDeviceLost(camera, myGeneration, CameraOpenException(stateCallbackFailure(error), "Camera error $error"))
                    }

                    private fun onDeviceLost(camera: CameraDevice, generation: Int, error: Exception) {
                        camera.close()
                        if (continuation.isActive) {
                            continuation.resumeWith(Result.failure(error))
                            return
                        }
                        // The open already succeeded, so nobody is waiting on
                        // this callback. Before, it was silently dropped and the
                        // UI stayed "ready" on a frozen frame (doc 02 L4).
                        if (generation == openGeneration.get()) {
                            Log.w(TAG, "session lost: ${error.message}")
                            cameraDevice = null
                            captureSession = null
                            _disconnects.update { it + 1 }
                        }
                    }
                },
                cameraHandler
            )
        } catch (e: Exception) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
        }
    }

    /**
     * The still ImageReader with its one permanent listener (design doc 03
     * §3.2.3): every Image is closed straight away and its bytes handed to
     * the matcher, so a late image from a timed-out shot can neither fill the
     * reader.s queue nor reach the next shot. Becomes the engine.s reader.
     */
    private fun createStillReader(size: PixelSize): ImageReader {
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 3)
        imageReader = reader
        val matcher = FrameMatcher().also { frameMatcher = it }
        reader.setOnImageAvailableListener({ r ->
            val image = runCatching { r.acquireNextImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                val buffer = image.planes[0].buffer
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                matcher.onImage(image.timestamp, bytes)
            } finally {
                image.close()
            }
        }, cameraHandler)
        return reader
    }

    private fun beginPreviewSession(
        device: CameraDevice,
        surface: Surface,
        reader: ImageReader,
        mode: CaptureMode,
        videoFps: Int,
        stabilizationEnabled: Boolean,
        myGeneration: Int,
        onResult: (Result<CameraOpenInfo>) -> Unit
    ) {
        try {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).also {
                it.addTarget(surface)
                // Full active-array crop on every request — without this
                // Camera2 applies its own default crop (often 80-90% of the
                // sensor), making the preview look more zoomed-in than
                // reality. GCam sets this on every request; so do we.
                it.set(CaptureRequest.SCALER_CROP_REGION, sensorArraySize)
                it.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, currentExposureCompensation)
                videoRequest = mode == CaptureMode.VIDEO
                videoStabilization = stabilizationEnabled
                if (videoRequest) {
                    IspTuning.applyToVideo(it, flashMode, isFrontCamera, supportsVendorAwb, stabilizationEnabled)
                } else {
                    IspTuning.applyToPreview(it, flashMode, isFrontCamera, supportsVendorAwb)
                }
                if (faceDetectMode != CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF) {
                    it.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, faceDetectMode)
                }
                if (mode == CaptureMode.VIDEO) {
                    applyVideoTuning(it, videoFps, stabilizationEnabled)
                } else {
                    // Q3.4: smooth framing in photo modes, long exposures in Night.
                    val ranges = characteristics?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                        ?.map { range -> range.lower..range.upper }.orEmpty()
                    CaptureRules.previewFpsRange(ranges, mode, videoFps)?.let { range ->
                        it.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(range.first, range.last))
                    }
                }
            }
            previewRequestBuilder = builder

            @Suppress("DEPRECATION")
            device.createCaptureSession(
                listOf(surface, reader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (myGeneration != openGeneration.get()) {
                            session.close()
                            return
                        }
                        captureSession = session
                        try {
                            session.repeatPreview(builder.build(), previewResults, cameraHandler)
                            val range = characteristics?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                            val step = characteristics?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
                            onResult(
                                Result.success(
                                    CameraOpenInfo(
                                        sensorOrientation = sensorOrientation,
                                        isFrontCamera = isFrontCamera,
                                        exposureMin = range?.lower ?: -12,
                                        exposureMax = range?.upper ?: 12,
                                        exposureStep = step?.toFloat()?.takeIf { it > 0f } ?: (1f / 3f),
                                        previewWidth = chosenPreviewWidth,
                                        previewHeight = chosenPreviewHeight,
                                        supportsManualFocus = (characteristics?.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f) > 0f
                                    )
                                )
                            )
                        } catch (e: Exception) {
                            onResult(Result.failure(e))
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        onResult(Result.failure(SessionConfigurationException("Preview session configuration failed")))
                    }
                },
                cameraHandler
            )
        } catch (e: Exception) {
            // Not just CameraAccessException — createCaptureSession also
            // throws a plain IllegalStateException ("CameraDevice was
            // already closed") synchronously if a newer open() call's
            // closeInternal() raced in between this call's generation check
            // (onOpened, above) and reaching this line — confirmed via
            // on-device crash log. That's a real, expected race (Compose can
            // restart Viewfinder's camera-open effect at any point), not a
            // programming error, so it's caught broadly and reported as a
            // failed open rather than left to crash the app.
            onResult(Result.failure(e))
        }
    }

    // ── Zoom ──────────────────────────────────────────────────────────────
    // API 30+: CONTROL_ZOOM_RATIO — the HAL seamlessly digitally zooms within
    // whichever physical lens is bound. Crossing into a DIFFERENT lens's
    // range is a real rebind, driven by CameraRepositoryImpl picking a new
    // activeCameraId (see LensDetector.bestLensFor), not by this method.
    // Below API 30: falls back to SCALER_CROP_REGION digital zoom.

    override fun setZoomRatio(ratio: Float) = onCamera {
        currentZoomRatio = ratio.coerceIn(0.1f, MAX_ZOOM_RATIO)
        val session = captureSession ?: return@onCamera
        val builder = previewRequestBuilder ?: return@onCamera
        try {
            if (usesZoomRatio()) {
                builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, currentZoomRatio)
                builder.set(CaptureRequest.SCALER_CROP_REGION, sensorArraySize)
            } else {
                builder.set(CaptureRequest.SCALER_CROP_REGION, cropRegionForZoom(currentZoomRatio.coerceAtLeast(1f)))
            }
            session.repeatPreview(builder.build(), previewResults, cameraHandler)
        } catch (e: Exception) {
            Log.e(TAG, "setZoomRatio: ${e.message}")
        }
    }

    /**
     * CONTROL_ZOOM_RATIO only works on a camera that advertises
     * CONTROL_ZOOM_RATIO_RANGE; plenty of Android 11+ HALs (LIMITED/LEGACY
     * especially) don.t, and silently ignore the key — zoom would do nothing.
     * Those fall back to the crop region (image-quality plan U-Frag.3/4).
     */
    private fun usesZoomRatio(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && characteristics?.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) != null

    private fun cropRegionForZoom(ratio: Float): Rect {
        if (ratio <= 1.01f) return sensorArraySize
        val halfW = (sensorArraySize.width() / (2f * ratio)).toInt()
        val halfH = (sensorArraySize.height() / (2f * ratio)).toInt()
        return Rect(
            sensorArraySize.centerX() - halfW, sensorArraySize.centerY() - halfH,
            sensorArraySize.centerX() + halfW, sensorArraySize.centerY() + halfH
        )
    }

    // ── Focus ─────────────────────────────────────────────────────────────

    /** Tap-to-focus — one-shot AF at [tapX],[tapY] (normalized view-local 0..1), auto-reverts to continuous AF after 3s. */
    override fun focusAt(tapX: Float, tapY: Float) = onCamera {
        if (maxAfRegions == 0) return@onCamera
        val session = captureSession ?: return@onCamera
        val builder = previewRequestBuilder ?: return@onCamera
        val focusRect = meteringRectFor(tapX, tapY) ?: return@onCamera

        clearAfRevert()
        setUserMetering(true)
        try {
            releaseAeLock(builder)
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(focusRect))
            builder.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(focusRect))
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
            session.captureOnce(builder.build())

            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            session.repeatPreview(builder.build(), previewResults, cameraHandler)

            val revert = Runnable {
                try {
                    builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
                    builder.set(CaptureRequest.CONTROL_AF_REGIONS, null)
                    builder.set(CaptureRequest.CONTROL_AE_REGIONS, null)
                    session.repeatPreview(builder.build(), previewResults, cameraHandler)
                } catch (_: Exception) { }
                setUserMetering(false) // a face in view is metered on again from the next frame
            }
            afRevertRunnable = revert
            cameraHandler.postDelayed(revert, 3000L)
        } catch (e: Exception) {
            Log.e(TAG, "focusAt: ${e.message}")
        }
    }

    /**
     * Long-press AE/AF lock — same region logic as [focusAt] but never
     * auto-reverts; see [unlockFocus]. AF locks via the one-shot trigger;
     * AE is locked (CONTROL_AE_LOCK) once AF settles, so exposure is metered
     * on the new point first instead of freezing the old exposure.
     *
     * Returns false when nothing could be locked (fixed-focus camera, no open
     * session, or the request failed), so the UI never shows a lock that
     * didn't happen.
     */
    override suspend fun lockFocusAt(tapX: Float, tapY: Float): Boolean = withContext(cameraDispatcher) {
        if (maxAfRegions == 0) return@withContext false
        val session = captureSession ?: return@withContext false
        val builder = previewRequestBuilder ?: return@withContext false
        val focusRect = meteringRectFor(tapX, tapY) ?: return@withContext false

        clearAfRevert()
        setUserMetering(true)
        try {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(focusRect))
            builder.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(focusRect))
            builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
            session.captureOnce(builder.build())

            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            val token = aeLockToken.incrementAndGet()
            session.repeatPreview(
                builder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(s: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                        recordPreview(result)
                        val afState = result.get(CaptureResult.CONTROL_AF_STATE)
                        if (afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                            afState == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED
                        ) {
                            applyPendingAeLock(token)
                        }
                    }
                },
                cameraHandler
            )
            // Some HALs never report a locked AF state — lock AE anyway after
            // a bounded wait rather than leaving exposure free-running.
            cameraHandler.postDelayed({ applyPendingAeLock(token) }, AE_LOCK_FALLBACK_MS)
            true
        } catch (e: Exception) {
            Log.e(TAG, "lockFocusAt: ${e.message}")
            false
        }
    }

    /** Sets CONTROL_AE_LOCK if [token] is still the current lock request (not cancelled by unlock/tap/close since). */
    private fun applyPendingAeLock(token: Int) {
        if (!aeLockToken.compareAndSet(token, token + 1)) return
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        try {
            builder.set(CaptureRequest.CONTROL_AE_LOCK, true)
            session.repeatPreview(builder.build(), previewResults, cameraHandler)
        } catch (e: Exception) {
            Log.e(TAG, "applyPendingAeLock: ${e.message}")
        }
    }

    /** Cancels any pending AE lock and releases a held one on [builder]. */
    private fun releaseAeLock(builder: CaptureRequest.Builder) {
        aeLockToken.incrementAndGet()
        builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
    }

    override fun unlockFocus() = onCamera {
        val session = captureSession ?: return@onCamera
        val builder = previewRequestBuilder ?: return@onCamera
        clearAfRevert()
        try {
            releaseAeLock(builder)
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
            session.captureOnce(builder.build())

            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, null)
            builder.set(CaptureRequest.CONTROL_AE_REGIONS, null)
            session.repeatPreview(builder.build(), previewResults, cameraHandler)
        } catch (e: Exception) {
            Log.e(TAG, "unlockFocus: ${e.message}")
        }
        setUserMetering(false)
    }

    /** Manual focus distance in diopters (0 = infinity); negative reverts to continuous AF. Real hardware manual-focus control, not simulated. */
    override fun setFocusDistance(distance: Float) = onCamera {
        val session = captureSession ?: return@onCamera
        val builder = previewRequestBuilder ?: return@onCamera
        setUserMetering(distance >= 0f)
        try {
            releaseAeLock(builder)
            if (distance < 0f) {
                builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            } else {
                builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, distance)
            }
            session.repeatPreview(builder.build(), previewResults, cameraHandler)
        } catch (e: Exception) {
            Log.e(TAG, "setFocusDistance: ${e.message}")
        }
    }

    private fun clearAfRevert() {
        afRevertRunnable?.let { cameraHandler.removeCallbacks(it) }
        afRevertRunnable = null
    }

    /**
     * Maps a normalized (0..1) portrait-viewfinder tap to a sensor-space
     * metering rectangle covering ~6% of the sensor's shorter side,
     * accounting for sensor rotation and for the part of the sensor the
     * preview shows (a 16:9 video preview is a crop of a 4:3 sensor, so
     * mapping onto the full array put the focus point off what was tapped).
     */
    private fun meteringRectFor(tapX: Float, tapY: Float): MeteringRectangle? {
        val sw = sensorArraySize.width().toFloat()
        val sh = sensorArraySize.height().toFloat()
        val (nx, ny) = when (sensorOrientation) {
            90 -> tapY to (1f - tapX)
            270 -> (1f - tapY) to tapX
            180 -> (1f - tapX) to (1f - tapY)
            else -> tapX to tapY
        }
        val crop = previewSensorCrop(sensorArraySize.width(), sensorArraySize.height(), chosenPreviewWidth, chosenPreviewHeight)
        val sx = (crop.left + nx * crop.width) * sw
        val sy = (crop.top + ny * crop.height) * sh
        val half = (minOf(sw, sh) * 0.06f).toInt().coerceAtLeast(100)
        val l = (sx - half).toInt().coerceIn(0, sensorArraySize.width() - 1)
        val t = (sy - half).toInt().coerceIn(0, sensorArraySize.height() - 1)
        val w = (half * 2).coerceIn(1, sensorArraySize.width() - l)
        val h = (half * 2).coerceIn(1, sensorArraySize.height() - t)
        return MeteringRectangle(l, t, w, h, MeteringRectangle.METERING_WEIGHT_MAX)
    }

    // ── Flash / exposure ─────────────────────────────────────────────────

    override fun setFlashMode(mode: FlashMode) = onCamera {
        flashMode = mode
        val session = captureSession ?: return@onCamera
        val builder = previewRequestBuilder ?: return@onCamera
        try {
            if (videoRequest) {
                IspTuning.applyToVideo(builder, flashMode, isFrontCamera, supportsVendorAwb, videoStabilization)
            } else {
                IspTuning.applyToPreview(builder, flashMode, isFrontCamera, supportsVendorAwb)
            }
            session.repeatPreview(builder.build(), previewResults, cameraHandler)
        } catch (e: Exception) {
            Log.e(TAG, "setFlashMode: ${e.message}")
        }
    }

    override fun setJpegLocation(location: Location?) = onCamera { jpegLocation = location }

    private fun supportsRequestKey(key: CaptureRequest.Key<*>): Boolean =
        characteristics?.availableCaptureRequestKeys?.contains(key) == true

    override fun setExposureCompensation(value: Int) = onCamera { applyExposureCompensation(value) }

    /** Camera thread only. Returns the value actually set (clamped to the device range). */
    private fun applyExposureCompensation(value: Int): Int {
        val range = characteristics?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        currentExposureCompensation = if (range != null) value.coerceIn(range.lower, range.upper) else value
        lastExposureChangeNanos = System.nanoTime()
        val session = captureSession ?: return currentExposureCompensation
        val builder = previewRequestBuilder ?: return currentExposureCompensation
        try {
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, currentExposureCompensation)
            session.repeatPreview(builder.build(), previewResults, cameraHandler)
        } catch (e: Exception) {
            Log.e(TAG, "setExposureCompensation: ${e.message}")
        }
        return currentExposureCompensation
    }

    // ── Preview meter ─────────────────────────────────────────────────────
    // Every preview request reports here, so a still can ask what AE is
    // actually doing (HDR brackets, flash precapture) instead of waiting a
    // fixed time. Camera thread only.

    private var latestPreview: PreviewMeter? = null
    private val previewWaiters = mutableListOf<Pair<(PreviewMeter) -> Boolean, CompletableDeferred<PreviewMeter>>>()

    private val previewResults = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            recordPreview(result)
        }
    }

    private fun recordPreview(result: TotalCaptureResult) {
        val meter = PreviewMeter(
            atNanos = System.nanoTime(),
            aeState = result.get(CaptureResult.CONTROL_AE_STATE),
            aeCompensation = result.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION),
            exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
            iso = result.get(CaptureResult.SENSOR_SENSITIVITY),
            postRawBoost = result.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST)
        )
        latestPreview = meter
        if (faceDetectMode != CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF) meterOnFaces(result)
        if (previewWaiters.isEmpty()) return
        val done = previewWaiters.filter { (matches, _) -> matches(meter) }
        previewWaiters.removeAll(done)
        done.forEach { (_, deferred) -> deferred.complete(meter) }
    }

    /**
     * Face metering (plan PLAN_SKIN_AND_ZOOM S1.2): exposure and focus follow
     * the largest face the camera reports, unless the user has tapped, locked
     * or set manual focus. Camera thread only.
     */
    private fun meterOnFaces(result: TotalCaptureResult) {
        val faces = result.get(CaptureResult.STATISTICS_FACES).orEmpty().map { face ->
            val b = face.bounds
            FaceBox(b.left, b.top, b.right, b.bottom, face.score)
        }
        facesInView = faces.count { it.score >= FaceMeteringTracker.MIN_SCORE }
        if (userOwnsMetering) return
        val decision = faceTracker.onFaces(faces, System.nanoTime() / 1_000_000)
        if (decision == MeteringDecision.Keep) return
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        val regions = (decision as? MeteringDecision.Meter)?.region?.let { r ->
            arrayOf(MeteringRectangle(r.left, r.top, r.width, r.height, MeteringRectangle.METERING_WEIGHT_MAX))
        }
        try {
            builder.set(CaptureRequest.CONTROL_AE_REGIONS, regions)
            if (maxAfRegions > 0) builder.set(CaptureRequest.CONTROL_AF_REGIONS, regions)
            session.repeatPreview(builder.build(), previewResults, cameraHandler)
            Log.i(TAG, if (regions == null) "face metering: off" else "face metering: ${regions[0].rect}")
        } catch (e: Exception) {
            Log.w(TAG, "face metering: ${e.message}")
        }
    }

    /** A tap, lock or manual focus takes the metering regions; [owns] = false hands them back to faces. */
    private fun setUserMetering(owns: Boolean) {
        userOwnsMetering = owns
        faceTracker.reset()
    }

    /** The next preview meter (from now on) that [matches], or null after [timeoutMs]. Call on the camera thread. */
    private suspend fun awaitPreview(timeoutMs: Long, matches: (PreviewMeter) -> Boolean): PreviewMeter? {
        val waiter = matches to CompletableDeferred<PreviewMeter>()
        previewWaiters += waiter
        return try {
            withTimeoutOrNull(timeoutMs) { waiter.second.await() }
        } finally {
            previewWaiters.remove(waiter)
        }
    }

    /** JPEG quality is a still-request setting only (IspTuning.applyToCapture) — it never needs a reopen. */
    override fun setJpegQuality(value: Int) = onCamera {
        jpegQuality = value
    }

    // ── Still capture ─────────────────────────────────────────────────────

    /**
     * Fires one TEMPLATE_STILL_CAPTURE request at the current zoom/exposure/
     * flash state and returns the HAL's JPEG bytes. Decoding is the caller's
     * job, off the camera thread (it used to block capture callbacks for
     * ~100-250 ms per frame; doc 03 P6) — see [decodeUprightJpeg].
     *
     * Fails after [STILL_CAPTURE_TIMEOUT_MS] instead of waiting forever. A
     * timed-out frame is cancelled in the matcher, so if it arrives later it
     * is closed and dropped, never handed to the next shot.
     */
    override suspend fun captureStill(): ByteArray = lifecycleMutex.withLock {
        withContext(cameraDispatcher) {
            val (session, _, _) = openSession()
            // Flash ON/AUTO: let AE meter for the flash first (doc 03 §3.2.2, plan 4.4).
            if (flashMode != FlashMode.OFF) precaptureLocked(session)
            stillLocked()
        }
    }

    private fun openSession(): Triple<CameraCaptureSession, CameraDevice, ImageReader> {
        val session = captureSession
        val device = cameraDevice
        val reader = imageReader
        if (session == null || device == null || reader == null) error("Camera not open")
        return Triple(session, device, reader)
    }

    /**
     * Camera2's AE precapture sequence: trigger it, wait for AE to enter
     * PRECAPTURE (some HALs skip it), then for it to leave. Without it a flash
     * still is exposed for the scene without the flash. Bounded: a HAL that
     * never reports goes ahead after the timeouts. Lock held, camera thread.
     */
    private suspend fun precaptureLocked(session: CameraCaptureSession) {
        val builder = previewRequestBuilder ?: return
        val triggeredAt = System.nanoTime()
        try {
            builder.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START)
            session.capture(builder.build(), previewResults, cameraHandler)
        } catch (e: Exception) {
            Log.w(TAG, "precapture trigger: ${e.message}")
            return
        } finally {
            builder.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE)
        }
        val entered = awaitPreview(PRECAPTURE_START_TIMEOUT_MS) { it.atNanos > triggeredAt && it.aeState == HdrBracketPlan.AE_STATE_PRECAPTURE }
        val settled = awaitPreview(PRECAPTURE_DONE_TIMEOUT_MS) { it.atNanos > triggeredAt && it.aeState != HdrBracketPlan.AE_STATE_PRECAPTURE }
        Log.i(TAG, "precapture: entered=${entered != null} settled=${settled?.aeState} in ${(System.nanoTime() - triggeredAt) / 1_000_000} ms")
    }

    /** One still at the current settings. Lock held, camera thread. [configure] adjusts the request (HDR). */
    private suspend fun stillLocked(configure: (CaptureRequest.Builder) -> Unit = {}): ByteArray {
        val (session, device, reader) = openSession()
        val matcher = frameMatcher
        var jobId = 0L

        return try {
            withTimeoutOrNull(STILL_CAPTURE_TIMEOUT_MS) {
                suspendCancellableCoroutine<ByteArray> { continuation ->
                    jobId = matcher.begin { continuation.resumeWith(it) }
                    val job = jobId
                    try {
                        session.capture(
                            stillRequestBuilder(device, reader).apply(configure).build(),
                            object : CameraCaptureSession.CaptureCallback() {
                                override fun onCaptureStarted(session: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long) {
                                    matcher.onStarted(job, timestamp)
                                }

                                // What the HAL actually used — the evidence for Q3.2
                                // (post-RAW boost) and Q3.1 (whether ZSL took effect).
                                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                                    val zsl = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) result.get(CaptureResult.CONTROL_ENABLE_ZSL) else null
                                    Log.i(
                                        TAG,
                                        "still: iso=${result.get(CaptureResult.SENSOR_SENSITIVITY)} " +
                                            "postRawBoost=${result.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST)} " +
                                            "exposureNs=${result.get(CaptureResult.SENSOR_EXPOSURE_TIME)} zsl=$zsl"
                                    )
                                }

                                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                                    matcher.onFailed(job, IllegalStateException("Capture failed: reason=${failure.reason}"))
                                }
                            },
                            cameraHandler
                        )
                    } catch (e: Exception) {
                        matcher.onFailed(job, e)
                    }
                }
            } ?: error("Still capture timed out after ${STILL_CAPTURE_TIMEOUT_MS} ms")
        } finally {
            if (matcher.isWaiting(jobId)) {
                // Timed out or cancelled with the request possibly still in
                // flight: drop its frame, abort it, and restart the preview
                // (abortCaptures also clears the repeating request).
                matcher.cancel(jobId)
                abortStillCapture(session)
            }
        }
    }

    /**
     * Night's frames in one Camera2 burst (design doc 03 §3.2.1, §3.2.3):
     * back to back at the same settings, so less moves between them than
     * with separate shots. Each frame is matched to its own request by
     * timestamp; the burst times out as a whole (frames × 1.5 s + 1 s), and
     * on timeout or cancellation what's still in flight is aborted and its
     * late images dropped. The camera is released only once the burst's
     * sequence has finished (quiescence), so the next shot can't overlap it.
     */
    override suspend fun captureBurst(count: Int): List<ByteArray> = lifecycleMutex.withLock {
        require(count > 0) { "burst of $count" }
        withContext(cameraDispatcher) {
            val frames = burstLocked(count).filterNotNull()
            Log.i(TAG, "burst: ${frames.size} of $count frames")
            if (frames.isEmpty()) error("Burst returned no frames")
            frames
        }
    }

    /**
     * The burst protocol: [count] requests (each adjusted by [configure]) in
     * one captureBurst; frame i of the result is request i's image, or null if
     * it failed or timed out. Returns only once the sequence has ended.
     * Lock held, camera thread.
     */
    private suspend fun burstLocked(count: Int, configure: (Int, CaptureRequest.Builder) -> Unit = { _, _ -> }): List<ByteArray?> {
        val (session, device, reader) = openSession()
        val matcher = frameMatcher
        val jobs = LongArray(count)
        val results = arrayOfNulls<Result<ByteArray>>(count)
        val sequenceEnded = CompletableDeferred<Unit>()

        try {
            withTimeoutOrNull(count * BURST_FRAME_TIMEOUT_MS + BURST_EXTRA_TIMEOUT_MS) {
                suspendCancellableCoroutine { continuation ->
                    var remaining = count
                    for (i in 0 until count) {
                        jobs[i] = matcher.begin { result ->
                            results[i] = result
                            remaining--
                            if (remaining == 0 && continuation.isActive) continuation.resumeWith(Result.success(Unit))
                        }
                    }
                    val requests = (0 until count).map { i ->
                        stillRequestBuilder(device, reader).apply {
                            // Each frame must be a new exposure, not one from the ZSL ring buffer.
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && supportsRequestKey(CaptureRequest.CONTROL_ENABLE_ZSL)) {
                                set(CaptureRequest.CONTROL_ENABLE_ZSL, false)
                            }
                            configure(i, this)
                            setTag(i)
                        }.build()
                    }
                    try {
                        session.captureBurst(
                            requests,
                            object : CameraCaptureSession.CaptureCallback() {
                                override fun onCaptureStarted(session: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long) {
                                    (request.tag as? Int)?.let { matcher.onStarted(jobs[it], timestamp) }
                                }

                                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                                    (request.tag as? Int)?.let { matcher.onFailed(jobs[it], IllegalStateException("Burst frame failed: reason=${failure.reason}")) }
                                }

                                override fun onCaptureSequenceCompleted(session: CameraCaptureSession, sequenceId: Int, frameNumber: Long) {
                                    sequenceEnded.complete(Unit)
                                }

                                override fun onCaptureSequenceAborted(session: CameraCaptureSession, sequenceId: Int) {
                                    sequenceEnded.complete(Unit)
                                }
                            },
                            cameraHandler
                        )
                    } catch (e: Exception) {
                        jobs.forEach { matcher.onFailed(it, e) }
                        sequenceEnded.complete(Unit)
                    }
                }
            }
        } finally {
            withContext(NonCancellable) {
                val inFlight = jobs.filter { matcher.isWaiting(it) }
                if (inFlight.isNotEmpty()) {
                    Log.w(TAG, "burst: ${inFlight.size} of $count frames still in flight, aborting")
                    inFlight.forEach { matcher.cancel(it) }
                    abortStillCapture(session)
                }
                // Quiescence: don't free the camera while the HAL still works on this burst.
                if (withTimeoutOrNull(BURST_QUIESCE_TIMEOUT_MS) { sequenceEnded.await() } == null) {
                    Log.w(TAG, "burst: no sequence end within ${BURST_QUIESCE_TIMEOUT_MS} ms")
                }
            }
        }
        return results.map { it?.getOrNull() }
    }

    /**
     * HDR's [under, normal, over] frames at ±[ev] stops, or just [normal] when
     * the scene or sensor leaves no useful bracket (design doc 03 §3.2.2).
     * Algorithm A (one manual-exposure burst) when the camera allows it and a
     * settled preview meter is at hand; otherwise B (AE compensation, one
     * bracket at a time, each shot once AE reports it has converged there).
     */
    override suspend fun captureBracket(ev: Float): List<ByteArray> = lifecycleMutex.withLock {
        withContext(cameraDispatcher) {
            openSession()
            manualBracketLocked(ev) ?: compensationBracketLocked(ev)
        }
    }

    /** Algorithm A, or null to fall back to B. */
    private suspend fun manualBracketLocked(ev: Float): List<ByteArray>? {
        val chars = characteristics ?: return null
        val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet().orEmpty()
        val manual = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps &&
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_READ_SENSOR_SETTINGS in caps
        // AE off also turns the flash off, so a flash shot brackets with B.
        if (!manual || flashMode != FlashMode.OFF) return null
        val exposureRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) ?: return null
        val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: return null
        val maxFrameDuration = chars.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION) ?: return null

        val meter = latestPreview.takeIf { HdrBracketPlan.meterUsable(it, System.nanoTime()) }
            ?: awaitPreview(HdrBracketPlan.SETTLE_TIMEOUT_MS) { HdrBracketPlan.meterUsable(it, System.nanoTime()) }
        if (meter == null) {
            Log.i(TAG, "bracket: no settled preview meter, using AE compensation")
            return null
        }
        val plan = HdrBracketPlan.manualBracket(meter, ev, exposureRange.lower..exposureRange.upper, isoRange.lower..isoRange.upper, maxFrameDuration)
        if (plan == null) {
            Log.i(TAG, "bracket: sensor range leaves < ±${HdrBracketPlan.MIN_USEFUL_EV} EV, one frame")
            return listOf(stillLocked())
        }
        Log.i(TAG, "bracket A: " + plan.joinToString { "${it.exposureNs / 1000}us iso${it.iso} (${"%.2f".format(it.achievedEv)} EV)" })
        val frames = burstLocked(plan.size) { i, request ->
            request.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            request.set(CaptureRequest.SENSOR_EXPOSURE_TIME, plan[i].exposureNs)
            request.set(CaptureRequest.SENSOR_SENSITIVITY, plan[i].iso)
            request.set(CaptureRequest.SENSOR_FRAME_DURATION, plan[i].frameDurationNs)
            meter.postRawBoost?.let { boost ->
                if (supportsRequestKey(CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST)) request.set(CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST, boost)
            }
        }
        // HDR needs all three; otherwise the normal frame alone (doc 03 §3.2.3 rule 7).
        if (frames.all { it != null }) return frames.filterNotNull()
        Log.w(TAG, "bracket A: ${frames.count { it == null }} of ${frames.size} frames missing")
        return listOf(frames[1] ?: stillLocked())
    }

    /** Algorithm B: compensation per bracket, waiting for AE to converge on it (cap 800 ms each). */
    private suspend fun compensationBracketLocked(ev: Float): List<ByteArray> {
        val chars = characteristics
        val range = chars?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val step = chars?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
        val base = currentExposureCompensation
        val (under, over) = hdrBracketSteps(base, step, range?.lower ?: base, range?.upper ?: base, ev)
        if (under == base && over == base) {
            Log.i(TAG, "bracket B: no compensation room, one frame")
            return listOf(stillLocked())
        }
        Log.i(TAG, "bracket B: steps $under / $base / $over (step ${"%.3f".format(step)} EV)")
        return try {
            listOf(under, base, over).map { steps ->
                val set = applyExposureCompensation(steps)
                val startedAt = System.nanoTime()
                val settled = awaitPreview(HdrBracketPlan.SETTLE_TIMEOUT_MS) { it.atNanos > startedAt && HdrBracketPlan.settledAt(it, set) }
                if (settled == null) Log.w(TAG, "bracket B: aeTimeout at $set")
                stillLocked()
            }
        } finally {
            withContext(NonCancellable) { applyExposureCompensation(base) }
        }
    }

    private fun stillRequestBuilder(device: CameraDevice, reader: ImageReader): CaptureRequest.Builder =
        device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).also {
            it.addTarget(reader.surface)
            IspTuning.applyToCapture(it, flashMode, isFrontCamera, supportsVendorAwb, jpegQuality)
            it.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, currentExposureCompensation)
            it.set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation)
            carryFocusAndExposureLock(it)
            // Q3.1: set both ways — some HALs default ZSL on for stills,
            // which would hand an HDR bracket a frame at the old exposure.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && supportsRequestKey(CaptureRequest.CONTROL_ENABLE_ZSL)) {
                val sinceExposureChangeMs = (System.nanoTime() - lastExposureChangeNanos) / 1_000_000
                it.set(
                    CaptureRequest.CONTROL_ENABLE_ZSL,
                    CaptureRules.zeroShutterLag(keySupported = true, flashOff = flashMode == FlashMode.OFF, msSinceExposureChange = sinceExposureChangeMs)
                )
            }
            // Q3.3: only when the user turned "Save location" on (null otherwise).
            jpegLocation?.let { location -> it.set(CaptureRequest.JPEG_GPS_LOCATION, location) }
            // Still capture is a fresh request (createCaptureRequest
            // doesn't inherit the repeating preview request's state), so
            // zoom must be reapplied explicitly here — otherwise the
            // saved photo would silently ignore the user's current pinch
            // /tick zoom level and capture at the sensor's default crop.
            if (usesZoomRatio()) {
                it.set(CaptureRequest.CONTROL_ZOOM_RATIO, currentZoomRatio)
                it.set(CaptureRequest.SCALER_CROP_REGION, sensorArraySize)
            } else {
                it.set(CaptureRequest.SCALER_CROP_REGION, cropRegionForZoom(currentZoomRatio.coerceAtLeast(1f)))
            }
        }

    private fun abortStillCapture(session: CameraCaptureSession) {
        if (session !== captureSession) return
        runCatching { session.abortCaptures() }
            .onFailure { Log.w(TAG, "abortCaptures: ${it.message}") }
        previewRequestBuilder?.let { builder ->
            runCatching { session.repeatPreview(builder.build(), previewResults, cameraHandler) }
                .onFailure { Log.w(TAG, "restart preview after abort: ${it.message}") }
        }
    }

    /**
     * A still capture is a fresh request, so without this an AE/AF lock or
     * manual focus distance set on the preview would be silently dropped for
     * the saved photo (IspTuning.applyToCapture sets continuous AF). Copies
     * the preview's lock/focus state over only when one is actually active.
     */
    private fun carryFocusAndExposureLock(capture: CaptureRequest.Builder) {
        val preview = previewRequestBuilder ?: return
        if (preview.get(CaptureRequest.CONTROL_AE_LOCK) == true) {
            capture.set(CaptureRequest.CONTROL_AE_LOCK, true)
            capture.set(CaptureRequest.CONTROL_AE_REGIONS, preview.get(CaptureRequest.CONTROL_AE_REGIONS))
        }
        when (preview.get(CaptureRequest.CONTROL_AF_MODE)) {
            CaptureRequest.CONTROL_AF_MODE_AUTO -> {
                capture.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                capture.set(CaptureRequest.CONTROL_AF_REGIONS, preview.get(CaptureRequest.CONTROL_AF_REGIONS))
            }
            CaptureRequest.CONTROL_AF_MODE_OFF -> {
                capture.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                capture.set(CaptureRequest.LENS_FOCUS_DISTANCE, preview.get(CaptureRequest.LENS_FOCUS_DISTANCE))
            }
        }
    }

    // ── Video recording ───────────────────────────────────────────────────

    override suspend fun startVideoRecording(width: Int, height: Int, fps: Int, useH265: Boolean, stabilizationEnabled: Boolean, audioEnabled: Boolean) {
        lifecycleMutex.withLock {
            withContext(cameraDispatcher) {
                check(!_isRecording.value) { "Already recording" }
                val device = cameraDevice ?: error("Camera not open")
                val reader = imageReader ?: error("Camera not open")
                val previewSurfaceRef = previewSurface ?: error("Preview surface not ready")
                val myGeneration = openGeneration.get()
                val (actualW, actualH) = bestVideoSize(width, height)
                val highSpeed = highSpeedRangeFor(actualW, actualH, fps)
                val bootTimeClock = characteristics?.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
                    CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
                val videoSurface = videoRecorder.prepare(
                    actualW, actualH, fps, useH265, audioEnabled,
                    capEncoderFps = highSpeed != null, bootTimeClock = bootTimeClock
                )
                if (highSpeed != null) Log.i(TAG, "recording ${actualW}x$actualH@$fps through the high-speed session, sensor $highSpeed")

                try {
                    if (highSpeed != null) {
                        beginHighSpeedRecordingSession(device, previewSurfaceRef, videoSurface, actualW, actualH, highSpeed, myGeneration)
                    } else {
                        beginRecordingSession(device, reader, previewSurfaceRef, videoSurface, fps, stabilizationEnabled, myGeneration)
                    }
                    _isRecording.value = true
                } catch (e: Throwable) {
                    // Before, a failed start left a prepared recorder and its
                    // cache file behind, and no preview session.
                    videoRecorder.discard()
                    if (openGeneration.get() == myGeneration) {
                        runCatching { restorePreviewSession(CaptureMode.VIDEO, fps, stabilizationEnabled) }
                            .onFailure { Log.e(TAG, "restore preview after failed record start: ${it.message}") }
                    }
                    throw e
                }
            }
        }
    }

    private suspend fun beginRecordingSession(
        device: CameraDevice,
        reader: ImageReader,
        previewSurfaceRef: Surface,
        videoSurface: Surface,
        fps: Int,
        stabilizationEnabled: Boolean,
        myGeneration: Int
    ) = suspendCancellableCoroutine<Unit> { continuation ->
        try {
            captureSession?.close()
            captureSession = null

            val fpsRanges = characteristics?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            val fpsRange = fpsRanges
                ?.filter { it.lower <= fps && it.upper >= fps }
                ?.minByOrNull { it.upper - it.lower }
                ?: Range(fps.coerceAtMost(30), fps.coerceAtMost(30))

            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(previewSurfaceRef)
                addTarget(videoSurface)
                set(CaptureRequest.SCALER_CROP_REGION, sensorArraySize)
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, currentExposureCompensation)
                IspTuning.applyToVideo(this, flashMode, isFrontCamera, supportsVendorAwb, stabilizationEnabled)
                applyVideoTuning(this, fps, stabilizationEnabled)
            }
            previewRequestBuilder = builder

            @Suppress("DEPRECATION")
            device.createCaptureSession(
                listOf(previewSurfaceRef, reader.surface, videoSurface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        // A close between createCaptureSession and here must not
                        // install a stale session (doc 02 L8).
                        if (myGeneration != openGeneration.get()) {
                            session.close()
                            if (continuation.isActive) continuation.resumeWith(Result.failure(IllegalStateException("Camera closed while starting recording")))
                            return
                        }
                        captureSession = session
                        try {
                            session.repeatPreview(builder.build(), previewResults, cameraHandler)
                            videoRecorder.start()
                            if (continuation.isActive) continuation.resumeWith(Result.success(Unit))
                        } catch (e: Exception) {
                            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(IllegalStateException("Video session configuration failed")))
                    }
                },
                cameraHandler
            )
        } catch (e: Exception) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
        }
    }

    /**
     * The high-speed AE range to record [fps] at [width]x[height] with, or
     * null when the normal session can do it (or nothing can). Phones like
     * the vivo list 60 fps only for high-speed sessions (plan PLAN_VIDEO V2.1).
     */
    private fun highSpeedRangeFor(width: Int, height: Int, fps: Int): Range<Int>? {
        val chars = characteristics ?: return null
        val normal = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        if (normal.any { fps in it.lower..it.upper }) return null
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
        val ranges = DeviceCameraCache.highSpeedRanges(map, PixelSize(width, height))
        return VideoOptions.highSpeedRange(fps, ranges)?.let { Range(it.first, it.last) }
    }

    /**
     * A constrained high-speed session: only the preview and the encoder, both
     * at the video size (the session's rule), no still reader. Requests go out
     * through [repeatPreview], which turns them into high-speed bursts.
     */
    private suspend fun beginHighSpeedRecordingSession(
        device: CameraDevice,
        previewSurfaceRef: Surface,
        videoSurface: Surface,
        width: Int,
        height: Int,
        fpsRange: Range<Int>,
        myGeneration: Int
    ) = suspendCancellableCoroutine<Unit> { continuation ->
        try {
            captureSession?.close()
            captureSession = null
            previewTexture?.setDefaultBufferSize(width, height)

            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(previewSurfaceRef)
                addTarget(videoSurface)
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, currentExposureCompensation)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                if (usesZoomRatio()) {
                    set(CaptureRequest.CONTROL_ZOOM_RATIO, currentZoomRatio)
                    set(CaptureRequest.SCALER_CROP_REGION, sensorArraySize)
                } else {
                    set(CaptureRequest.SCALER_CROP_REGION, cropRegionForZoom(currentZoomRatio.coerceAtLeast(1f)))
                }
            }
            previewRequestBuilder = builder

            @Suppress("DEPRECATION")
            device.createConstrainedHighSpeedCaptureSession(
                listOf(previewSurfaceRef, videoSurface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (myGeneration != openGeneration.get()) {
                            session.close()
                            if (continuation.isActive) continuation.resumeWith(Result.failure(IllegalStateException("Camera closed while starting recording")))
                            return
                        }
                        captureSession = session
                        try {
                            session.repeatPreview(builder.build(), previewResults, cameraHandler)
                            videoRecorder.start()
                            if (continuation.isActive) continuation.resumeWith(Result.success(Unit))
                        } catch (e: Exception) {
                            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(IllegalStateException("High-speed video session configuration failed")))
                    }
                },
                cameraHandler
            )
        } catch (e: Exception) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
        }
    }

    /** A repeating request; a high-speed session needs it as a burst of high-speed requests. */
    private fun CameraCaptureSession.repeatPreview(
        request: CaptureRequest,
        callback: CameraCaptureSession.CaptureCallback?,
        handler: android.os.Handler?
    ) {
        if (this is CameraConstrainedHighSpeedCaptureSession) {
            setRepeatingBurst(createHighSpeedRequestList(request), callback, handler)
        } else {
            setRepeatingRequest(request, callback, handler)
        }
    }

    /** A one-off request (AF trigger); a high-speed session needs it as a burst too. */
    private fun CameraCaptureSession.captureOnce(request: CaptureRequest) {
        if (this is CameraConstrainedHighSpeedCaptureSession) {
            captureBurst(createHighSpeedRequestList(request), null, cameraHandler)
        } else {
            capture(request, null, cameraHandler)
        }
    }

    /** Stops recording, publishes the clip, and restores the plain preview session. */
    override suspend fun stopVideoRecording(mode: CaptureMode, videoFps: Int, stabilizationEnabled: Boolean): RecordingResult =
        withContext(NonCancellable) {
            lifecycleMutex.withLock {
                val result = finishRecordingLocked() ?: return@withLock RecordingResult.Discarded("not recording")
                withContext(cameraDispatcher) {
                    runCatching { restorePreviewSession(mode, videoFps, stabilizationEnabled) }
                        .onFailure { Log.e(TAG, "Failed to restore preview after recording: ${it.message}") }
                }
                result
            }
        }

    /**
     * Stops an active recording and publishes (or discards) the clip — only
     * returns once that's done (design doc 03 §3.6 RecordingResult), and
     * never cancellably: a half-finalised MP4 is a lost clip. Must be called
     * with [lifecycleMutex] held. Null if nothing was recording.
     */
    private suspend fun finishRecordingLocked(): RecordingResult? = withContext(NonCancellable) {
        if (!_isRecording.value) return@withContext null
        withContext(cameraDispatcher) { runCatching { captureSession?.stopRepeating() } }
        val result = withContext(Dispatchers.IO) { videoRecorder.stop() }
        _isRecording.value = false
        _recordingResults.value = RecordingEvent(++recordingSeq, result)
        Log.i(TAG, "recording finished: $result")
        result
    }

    /** Camera thread. Rebuilds the plain preview session on the open device after recording. */
    private suspend fun restorePreviewSession(mode: CaptureMode, videoFps: Int, stabilizationEnabled: Boolean) {
        captureSession?.close()
        captureSession = null
        val device = cameraDevice ?: return
        val surface = previewSurface ?: return
        val reader = imageReader ?: return
        val myGeneration = openGeneration.get()
        // A high-speed recording resized the preview buffers to the video size.
        previewTexture?.setDefaultBufferSize(chosenPreviewWidth, chosenPreviewHeight)
        suspendCancellableCoroutine<Unit> { continuation ->
            beginPreviewSession(device, surface, reader, mode, videoFps, stabilizationEnabled, myGeneration) { result ->
                if (continuation.isActive) {
                    result.fold(
                        onSuccess = { continuation.resumeWith(Result.success(Unit)) },
                        onFailure = { continuation.resumeWith(Result.failure(it)) }
                    )
                }
            }
        }
    }

    private fun applyVideoTuning(builder: CaptureRequest.Builder, targetFps: Int, stabilizationEnabled: Boolean) {
        val fpsRanges = characteristics?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
        val bestRange = fpsRanges
            ?.filter { it.lower <= targetFps && it.upper >= targetFps }
            ?.minByOrNull { it.upper - it.lower }
        if (bestRange != null) {
            builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, bestRange)
        }
        val mode = if (stabilizationEnabled) CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
        val oisMode = if (stabilizationEnabled) CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON else CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF
        try {
            builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, mode)
            builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, oisMode)
        } catch (_: Exception) { }
    }

    private fun bestVideoSize(requestedW: Int, requestedH: Int): Pair<Int, Int> {
        val configMap = characteristics?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = configMap?.getOutputSizes(android.media.MediaRecorder::class.java) ?: return requestedW to requestedH
        val best = sizes.filter { it.width <= requestedW && it.height <= requestedH }.maxByOrNull { it.width.toLong() * it.height }
        if (best != null) return best.width to best.height
        val smallest = sizes.minByOrNull { it.width.toLong() * it.height } ?: return 1920 to 1080
        return smallest.width to smallest.height
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────

    /**
     * Finishes any recording (the clip is saved, not lost — doc 02 L2), then
     * closes the device on the camera thread. Not cancellable, so a cleared
     * ViewModel scope can't leave the camera open. Safe to call twice.
     */
    override suspend fun close() = withContext(NonCancellable) {
        lifecycleMutex.withLock {
            finishRecordingLocked()
            withContext(cameraDispatcher) { closeInternal() }
        }
    }

    /** Camera thread only. Idempotent. */
    private fun closeInternal() {
        // Also invalidates any open() still in flight — without this, a late
        // onOpened/onConfigured from a call that was already superseded (or
        // that raced against an explicit close/pause) could still write
        // cameraDevice/captureSession after this function returns them to
        // null, undoing the close.
        openGeneration.incrementAndGet()
        latestPreview = null
        aeLockToken.incrementAndGet()
        clearAfRevert()
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        frameMatcher = FrameMatcher()
        previewRequestBuilder = null
        // Only the Surface wrapper — the SurfaceTexture belongs to Viewfinder,
        // which releases it after this close (see CameraViewModel.releaseSurface).
        previewSurface?.release()
        previewSurface = null
        previewTexture = null
    }

    // ── Vendor extension stills (image-quality plan U-Ext) ─────────────────

    /**
     * One still processed by the phone maker's own engine for [extension]
     * (e.g. EXTENSION_NIGHT) through a CameraExtensionSession, then back to
     * the normal session in [mode]. The device stays open; the regular
     * session is paused only for this shot, under the lifecycle lock so
     * nothing else touches the camera meanwhile. Only the keys every
     * extension supports are set (JPEG orientation and quality) — extension
     * sessions often accept little else (U-Ext.4). Throws if anything fails;
     * the caller falls back to rrr's own processing (U-Ext.3).
     */
    override suspend fun captureExtensionStill(extension: Int, mode: CaptureMode): ByteArray {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) error("Camera extensions need Android 12")
        return captureExtensionStillApi31(extension, mode)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private suspend fun captureExtensionStillApi31(extension: Int, mode: CaptureMode): ByteArray = lifecycleMutex.withLock {
        withContext(cameraDispatcher) {
            val device = cameraDevice ?: error("Camera not open")
            val surface = previewSurface ?: error("No preview surface")
            val texture = previewTexture ?: error("No preview texture")
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val extensionInfo = manager.getCameraExtensionCharacteristics(device.id)
            check(extension in extensionInfo.supportedExtensions) { "Extension $extension not supported on camera ${device.id}" }

            val jpegSize = extensionInfo.getExtensionSupportedSizes(extension, ImageFormat.JPEG)
                .filter { it.width.toLong() * it.height <= MAX_JPEG_PIXELS }
                .maxByOrNull { it.width.toLong() * it.height } ?: error("No JPEG size for extension $extension")
            val previewSizes = extensionInfo.getExtensionSupportedSizes(extension, SurfaceTexture::class.java)
            val previewSize = choosePreviewSize(previewSizes.map { PixelSize(it.width, it.height) }, PHOTO_PREVIEW_RATIO)
                ?: error("No preview size for extension $extension")

            val executor = Executor { cameraHandler.post(it) }
            val reader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2)
            var session: CameraExtensionSession? = null
            runCatching { captureSession?.close() }
            captureSession = null
            texture.setDefaultBufferSize(previewSize.width, previewSize.height)
            try {
                withTimeoutOrNull(EXTENSION_CAPTURE_TIMEOUT_MS) {
                    suspendCancellableCoroutine<ByteArray> { continuation ->
                        reader.setOnImageAvailableListener({ r ->
                            val image = runCatching { r.acquireNextImage() }.getOrNull() ?: return@setOnImageAvailableListener
                            try {
                                val buffer = image.planes[0].buffer
                                val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
                                if (continuation.isActive) continuation.resumeWith(Result.success(bytes))
                            } finally {
                                image.close()
                            }
                        }, cameraHandler)

                        val outputs = listOf(
                            OutputConfiguration(surface),
                            OutputConfiguration(reader.surface)
                        )
                        val fail = { e: Throwable -> if (continuation.isActive) continuation.resumeWith(Result.failure(e)) }
                        val config = ExtensionSessionConfiguration(
                            extension, outputs, executor,
                            object : CameraExtensionSession.StateCallback() {
                                override fun onConfigured(s: CameraExtensionSession) {
                                    session = s
                                    runCatching {
                                        val preview = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(surface) }
                                        s.setRepeatingRequest(preview.build(), executor, object : CameraExtensionSession.ExtensionCaptureCallback() {})
                                        val still = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                                            addTarget(reader.surface)
                                            set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation)
                                            set(CaptureRequest.JPEG_QUALITY, jpegQuality.toByte())
                                        }
                                        s.capture(still.build(), executor, object : CameraExtensionSession.ExtensionCaptureCallback() {
                                            override fun onCaptureFailed(session: CameraExtensionSession, request: CaptureRequest) {
                                                fail(IllegalStateException("Extension capture failed"))
                                            }
                                        })
                                    }.onFailure(fail)
                                }

                                override fun onConfigureFailed(s: CameraExtensionSession) {
                                    fail(IllegalStateException("Extension session configuration failed"))
                                }
                            }
                        )
                        runCatching { device.createExtensionSession(config) }.onFailure(fail)
                    }
                } ?: error("Extension capture timed out after $EXTENSION_CAPTURE_TIMEOUT_MS ms")
            } finally {
                runCatching { session?.close() }
                runCatching { reader.close() }
                texture.setDefaultBufferSize(chosenPreviewWidth, chosenPreviewHeight)
                runCatching { restorePreviewSession(mode, videoFps = 30, stabilizationEnabled = false) }
                    .onFailure { Log.e(TAG, "restore preview after extension capture: ${it.message}") }
            }
        }
    }
}

/**
 * CaptureRequest.JPEG_ORIENTATION only makes the HAL tag the output JPEG
 * with an EXIF orientation value — most devices don't physically rotate
 * the pixel data itself. BitmapFactory.decodeByteArray ignores EXIF
 * entirely, so without this every captured photo would come out sideways
 * (whatever raw orientation the sensor itself captured in). Reads the
 * tag from the same raw bytes and rotates the decoded bitmap to match,
 * so downstream code (HdrMerge, BokehBlur, FilterRenderer, the plain
 * createPendingPhoto path) always receives an already-upright bitmap and
 * never needs to special-case EXIF itself.
 *
 * CPU-heavy (a full 16 MP decode): call it off Main and off the camera thread.
 */
fun decodeUprightJpeg(bytes: ByteArray): Bitmap? {
    val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val rotationDegrees = uprightRotation(bytes, raw.width, raw.height)
    if (rotationDegrees == 0) return raw
    val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
    val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    if (rotated !== raw) raw.recycle()
    return rotated
}

/**
 * Clockwise degrees that turn the stored [width]×[height] pixels of [bytes]
 * upright — what [decodeUprightJpeg] applies; the tiled Night merge applies
 * it band by band instead.
 */
fun uprightRotation(bytes: ByteArray, width: Int, height: Int): Int {
    val orientation = ExifInterface(ByteArrayInputStream(bytes))
        .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    val tagged = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        else -> 0
    }
    return CaptureRules.rotationToApply(tagged, width, height)
}

/** The HAL rejected a session's stream combination (onConfigureFailed) — the one failure a smaller still size can fix. */
private class SessionConfigurationException(message: String) : IllegalStateException(message)
