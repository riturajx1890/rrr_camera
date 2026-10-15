package com.rrrcamera.app.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.exifinterface.media.ExifInterface
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import java.io.ByteArrayInputStream
import kotlinx.coroutines.suspendCancellableCoroutine

private const val TAG = "CameraEngine"
private const val MAX_JPEG_PIXELS = 16_000_000L
private const val DEFAULT_PREVIEW_WIDTH = 1440
private const val DEFAULT_PREVIEW_HEIGHT = 1080
private const val MAX_ZOOM_RATIO = 10f
private const val AE_LOCK_FALLBACK_MS = 1500L

/** What the very first frame told us about the camera that just opened — used to seed UI-facing state (rotation, exposure slider range, and the exact preview buffer size Viewfinder needs to compute its TextureView transform). */
data class CameraOpenInfo(
    val sensorOrientation: Int,
    val isFrontCamera: Boolean,
    val exposureMin: Int,
    val exposureMax: Int,
    /** CONTROL_AE_COMPENSATION_STEP as EV per compensation index — needed to convert an EV-based UI range (e.g. -2..+3 EV) into the index units CONTROL_AE_EXPOSURE_COMPENSATION actually takes. */
    val exposureStep: Float,
    val previewWidth: Int,
    val previewHeight: Int
)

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
 */
class CameraEngine(private val context: Context) {

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewRequestBuilder: CaptureRequest.Builder? = null
    private var previewSurface: Surface? = null

    private var characteristics: CameraCharacteristics? = null
    private var sensorArraySize: Rect = Rect(0, 0, 4000, 3000)
    private var sensorOrientation: Int = 90
    private var isFrontCamera: Boolean = false
    private var maxAfRegions: Int = 0
    private var supportsVendorAwb: Boolean = false
    private var chosenPreviewWidth = DEFAULT_PREVIEW_WIDTH
    private var chosenPreviewHeight = DEFAULT_PREVIEW_HEIGHT

    private var flashMode: FlashMode = FlashMode.OFF
    private var jpegQuality: Int = 97
    private var currentExposureCompensation: Int = 0
    private var currentZoomRatio: Float = 1f

    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private var afRevertRunnable: Runnable? = null

    private val videoRecorder by lazy { VideoRecorder(context) }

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

    /**
     * Opens [cameraId] and starts the preview session on [surfaceTexture].
     * Only resumes once the repeating preview request has actually started
     * (not just once CameraDevice.open() succeeded) — a caller awaiting this
     * can safely assume frames are about to arrive.
     */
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
    ): CameraOpenInfo = suspendCancellableCoroutine { continuation ->
        closeInternal()
        val myGeneration = openGeneration.incrementAndGet()

        this.flashMode = flashMode
        this.jpegQuality = jpegQuality
        currentExposureCompensation = 0
        currentZoomRatio = 1f

        startBackgroundThread()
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

            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)

            // Preview size closest to 4:3 among device-supported SurfaceTexture
            // sizes — using an actually-supported size (not a hardcoded
            // fallback) avoids Camera2 silently cropping to fit.
            val targetRatio = 4f / 3f
            val chosenPreview = (map?.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray())
                .filter { it.width <= 1920 && it.height <= 1080 && it.width >= 640 }
                .minByOrNull { kotlin.math.abs(it.width.toFloat() / it.height - targetRatio) }
                ?: Size(DEFAULT_PREVIEW_WIDTH, DEFAULT_PREVIEW_HEIGHT)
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

            val reader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 3)
            imageReader = reader

            surfaceTexture.setDefaultBufferSize(chosenPreviewWidth, chosenPreviewHeight)
            val surface = Surface(surfaceTexture).also { previewSurface = it }

            Log.d(
                TAG,
                "open($cameraId) ${sensorOrientation}° front=$isFrontCamera " +
                    "preview=${chosenPreviewWidth}x${chosenPreviewHeight} jpeg=${jpegSize.width}x${jpegSize.height}"
            )

            manager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (myGeneration != openGeneration.get()) {
                            camera.close()
                            return
                        }
                        cameraDevice = camera
                        beginPreviewSession(camera, surface, reader, mode, videoFps, stabilizationEnabled, myGeneration) { result ->
                            if (continuation.isActive) {
                                result.fold(
                                    onSuccess = { continuation.resumeWith(Result.success(it)) },
                                    onFailure = { continuation.resumeWith(Result.failure(it)) }
                                )
                            }
                        }
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (myGeneration == openGeneration.get()) cameraDevice = null
                        if (continuation.isActive) continuation.resumeWith(Result.failure(IllegalStateException("Camera disconnected")))
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (myGeneration == openGeneration.get()) cameraDevice = null
                        if (continuation.isActive) continuation.resumeWith(Result.failure(IllegalStateException("Camera error $error")))
                    }
                },
                backgroundHandler
            )
        } catch (e: Exception) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
        }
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
                IspTuning.applyToPreview(it, flashMode, isFrontCamera, supportsVendorAwb)
                if (mode == CaptureMode.VIDEO) applyVideoTuning(it, videoFps, stabilizationEnabled)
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
                            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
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
                                        previewHeight = chosenPreviewHeight
                                    )
                                )
                            )
                        } catch (e: Exception) {
                            onResult(Result.failure(e))
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        onResult(Result.failure(IllegalStateException("Preview session configuration failed")))
                    }
                },
                backgroundHandler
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

    fun setZoomRatio(ratio: Float) {
        currentZoomRatio = ratio.coerceIn(0.1f, MAX_ZOOM_RATIO)
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, currentZoomRatio)
                builder.set(CaptureRequest.SCALER_CROP_REGION, sensorArraySize)
            } else {
                builder.set(CaptureRequest.SCALER_CROP_REGION, cropRegionForZoom(currentZoomRatio.coerceAtLeast(1f)))
            }
            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "setZoomRatio: ${e.message}")
        }
    }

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
    fun focusAt(tapX: Float, tapY: Float) {
        if (maxAfRegions == 0) return
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        val focusRect = meteringRectFor(tapX, tapY) ?: return

        clearAfRevert()
        try {
            releaseAeLock(builder)
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(focusRect))
            builder.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(focusRect))
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
            session.capture(builder.build(), null, backgroundHandler)

            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            session.setRepeatingRequest(builder.build(), null, backgroundHandler)

            val revert = Runnable {
                try {
                    builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
                    builder.set(CaptureRequest.CONTROL_AF_REGIONS, null)
                    builder.set(CaptureRequest.CONTROL_AE_REGIONS, null)
                    session.setRepeatingRequest(builder.build(), null, backgroundHandler)
                } catch (_: Exception) { }
            }
            afRevertRunnable = revert
            backgroundHandler?.postDelayed(revert, 3000L)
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
    fun lockFocusAt(tapX: Float, tapY: Float): Boolean {
        if (maxAfRegions == 0) return false
        val session = captureSession ?: return false
        val builder = previewRequestBuilder ?: return false
        val focusRect = meteringRectFor(tapX, tapY) ?: return false

        clearAfRevert()
        return try {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(focusRect))
            builder.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(focusRect))
            builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
            session.capture(builder.build(), null, backgroundHandler)

            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            val token = aeLockToken.incrementAndGet()
            session.setRepeatingRequest(
                builder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(s: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                        val afState = result.get(CaptureResult.CONTROL_AF_STATE)
                        if (afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                            afState == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED
                        ) {
                            applyPendingAeLock(token)
                        }
                    }
                },
                backgroundHandler
            )
            // Some HALs never report a locked AF state — lock AE anyway after
            // a bounded wait rather than leaving exposure free-running.
            backgroundHandler?.postDelayed({ applyPendingAeLock(token) }, AE_LOCK_FALLBACK_MS)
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
            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "applyPendingAeLock: ${e.message}")
        }
    }

    /** Cancels any pending AE lock and releases a held one on [builder]. */
    private fun releaseAeLock(builder: CaptureRequest.Builder) {
        aeLockToken.incrementAndGet()
        builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
    }

    fun unlockFocus() {
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        clearAfRevert()
        try {
            releaseAeLock(builder)
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
            session.capture(builder.build(), null, backgroundHandler)

            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, null)
            builder.set(CaptureRequest.CONTROL_AE_REGIONS, null)
            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "unlockFocus: ${e.message}")
        }
    }

    /** Manual focus distance in diopters (0 = infinity); negative reverts to continuous AF. Real hardware manual-focus control, not simulated. */
    fun setFocusDistance(distance: Float) {
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        try {
            releaseAeLock(builder)
            if (distance < 0f) {
                builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            } else {
                builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, distance)
            }
            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "setFocusDistance: ${e.message}")
        }
    }

    private fun clearAfRevert() {
        afRevertRunnable?.let { backgroundHandler?.removeCallbacks(it) }
        afRevertRunnable = null
    }

    /** Maps a normalized (0..1) portrait-viewfinder tap to a sensor-space metering rectangle covering ~6% of the sensor's shorter side, accounting for sensor rotation. */
    private fun meteringRectFor(tapX: Float, tapY: Float): MeteringRectangle? {
        val sw = sensorArraySize.width().toFloat()
        val sh = sensorArraySize.height().toFloat()
        val (sx, sy) = when (sensorOrientation) {
            90 -> tapY * sw to (1f - tapX) * sh
            270 -> (1f - tapY) * sw to tapX * sh
            180 -> (1f - tapX) * sw to (1f - tapY) * sh
            else -> tapX * sw to tapY * sh
        }
        val half = (minOf(sw, sh) * 0.06f).toInt().coerceAtLeast(100)
        val l = (sx - half).toInt().coerceIn(0, sensorArraySize.width() - 1)
        val t = (sy - half).toInt().coerceIn(0, sensorArraySize.height() - 1)
        val w = (half * 2).coerceIn(1, sensorArraySize.width() - l)
        val h = (half * 2).coerceIn(1, sensorArraySize.height() - t)
        return MeteringRectangle(l, t, w, h, MeteringRectangle.METERING_WEIGHT_MAX)
    }

    // ── Flash / exposure ─────────────────────────────────────────────────

    fun setFlashMode(mode: FlashMode) {
        flashMode = mode
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        try {
            IspTuning.applyToPreview(builder, flashMode, isFrontCamera, supportsVendorAwb)
            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "setFlashMode: ${e.message}")
        }
    }

    fun setExposureCompensation(value: Int) {
        val range = characteristics?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        currentExposureCompensation = if (range != null) value.coerceIn(range.lower, range.upper) else value
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        try {
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, currentExposureCompensation)
            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "setExposureCompensation: ${e.message}")
        }
    }

    fun setJpegQuality(value: Int) {
        jpegQuality = value
    }

    // ── Still capture ─────────────────────────────────────────────────────

    /** Fires one TEMPLATE_STILL_CAPTURE request at the current zoom/exposure/flash state and decodes the resulting JPEG. */
    suspend fun captureSingleFrame(): Bitmap = suspendCancellableCoroutine { continuation ->
        val session = captureSession
        val device = cameraDevice
        val reader = imageReader
        if (session == null || device == null || reader == null) {
            continuation.resumeWith(Result.failure(IllegalStateException("Camera not open")))
            return@suspendCancellableCoroutine
        }

        var expectedTimestamp = -1L
        reader.setOnImageAvailableListener(
            { r ->
                val image = r.acquireNextImage()
                if (image == null) return@setOnImageAvailableListener
                try {
                    if (image.timestamp == expectedTimestamp && continuation.isActive) {
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        val bitmap = decodeUprightJpeg(bytes)
                        continuation.resumeWith(
                            if (bitmap != null) Result.success(bitmap) else Result.failure(IllegalStateException("Could not decode captured JPEG"))
                        )
                    }
                } finally {
                    image.close()
                }
            },
            backgroundHandler
        )

        try {
            val captureBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).also {
                it.addTarget(reader.surface)
                IspTuning.applyToCapture(it, flashMode, isFrontCamera, supportsVendorAwb, jpegQuality)
                it.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, currentExposureCompensation)
                it.set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation)
                carryFocusAndExposureLock(it)
                // Still capture is a fresh request (createCaptureRequest
                // doesn't inherit the repeating preview request's state), so
                // zoom must be reapplied explicitly here — otherwise the
                // saved photo would silently ignore the user's current pinch
                // /tick zoom level and capture at the sensor's default crop.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    it.set(CaptureRequest.CONTROL_ZOOM_RATIO, currentZoomRatio)
                    it.set(CaptureRequest.SCALER_CROP_REGION, sensorArraySize)
                } else {
                    it.set(CaptureRequest.SCALER_CROP_REGION, cropRegionForZoom(currentZoomRatio.coerceAtLeast(1f)))
                }
            }
            session.capture(
                captureBuilder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureStarted(session: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long) {
                        expectedTimestamp = timestamp
                    }

                    override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(IllegalStateException("Capture failed: reason=${failure.reason}")))
                    }
                },
                backgroundHandler
            )
        } catch (e: Exception) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
        }

        continuation.invokeOnCancellation {
            runCatching { reader.setOnImageAvailableListener(null, backgroundHandler) }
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

    /**
     * CaptureRequest.JPEG_ORIENTATION only makes the HAL tag the output JPEG
     * with an EXIF orientation value — most devices don't physically rotate
     * the pixel data itself. BitmapFactory.decodeByteArray ignores EXIF
     * entirely, so without this every captured photo would come out sideways
     * (whatever raw orientation the sensor itself captured in). Reads the
     * tag from the same raw bytes and rotates the decoded bitmap to match,
     * so downstream code (HdrMerge, BokehBlur, FilterRenderer, the plain
     * writeNewPhoto path) always receives an already-upright bitmap and
     * never needs to special-case EXIF itself.
     */
    private fun decodeUprightJpeg(bytes: ByteArray): Bitmap? {
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val orientation = ExifInterface(ByteArrayInputStream(bytes))
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val rotationDegrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
        if (rotationDegrees == 0) return raw
        val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (rotated !== raw) raw.recycle()
        return rotated
    }

    // ── Video recording ───────────────────────────────────────────────────

    suspend fun startVideoRecording(width: Int, height: Int, fps: Int, useH265: Boolean, stabilizationEnabled: Boolean, audioEnabled: Boolean) {
        val device = cameraDevice ?: error("Camera not open")
        val reader = imageReader ?: error("Camera not open")
        val previewSurfaceRef = previewSurface ?: error("Preview surface not ready")
        val (actualW, actualH) = bestVideoSize(width, height)
        val videoSurface = videoRecorder.prepare(actualW, actualH, fps, useH265, audioEnabled)

        suspendCancellableCoroutine<Unit> { continuation ->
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
                    applyVideoTuning(this, fps, stabilizationEnabled)
                    IspTuning.applyToPreview(this, flashMode, isFrontCamera, supportsVendorAwb)
                }
                previewRequestBuilder = builder

                @Suppress("DEPRECATION")
                device.createCaptureSession(
                    listOf(previewSurfaceRef, reader.surface, videoSurface),
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(session: CameraCaptureSession) {
                            captureSession = session
                            try {
                                session.setRepeatingRequest(builder.build(), null, backgroundHandler)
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
                    backgroundHandler
                )
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(e))
            }
        }
    }

    /** Stops recording, returns the saved video's Uri (null if the clip was too short to save), and restores the plain preview session. */
    suspend fun stopVideoRecording(mode: CaptureMode, videoFps: Int, stabilizationEnabled: Boolean): android.net.Uri? {
        val uri = videoRecorder.stop()
        try {
            captureSession?.close()
            captureSession = null
            val device = cameraDevice
            val surface = previewSurface
            val reader = imageReader
            if (device != null && surface != null && reader != null) {
                val myGeneration = openGeneration.get()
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
        } catch (e: Exception) {
            Log.e(TAG, "Failed to restore preview after recording: ${e.message}")
        }
        return uri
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

    fun close() = closeInternal()

    private fun closeInternal() {
        // Also invalidates any open() still in flight — without this, a late
        // onOpened/onConfigured from a call that was already superseded (or
        // that raced against an explicit close/pause) could still write
        // cameraDevice/captureSession after this function returns them to
        // null, undoing the close.
        openGeneration.incrementAndGet()
        aeLockToken.incrementAndGet()
        clearAfRevert()
        try {
            captureSession?.close(); captureSession = null
            cameraDevice?.close(); cameraDevice = null
            imageReader?.close(); imageReader = null
        } finally {
            stopBackgroundThread()
        }
    }

    private fun startBackgroundThread() {
        stopBackgroundThread()
        backgroundThread = HandlerThread("CameraEngineBackground").also { it.start() }
        backgroundHandler = Handler(backgroundThread!!.looper)
    }

    private fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        try { backgroundThread?.join() } catch (_: InterruptedException) { }
        backgroundThread = null
        backgroundHandler = null
    }
}
