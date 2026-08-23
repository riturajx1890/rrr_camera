package com.rrrcamera.app.camera

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.Lens
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

private const val TAG = "CameraEngine"

class CameraEngine(private val context: Context) {

    private var cameraProvider: ProcessCameraProvider? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null

    // Without this, CameraX infers an aspect ratio from the SurfaceProvider's
    // view size — since our PreviewView spans the full screen, it was picking
    // something close to the device's native ~19.5:9 instead of the standard
    // 4:3 a camera viewfinder should use, so the preview looked stretched
    // full-screen instead of a boxed 4:3 area. Forcing it here fixes both
    // preview and capture (they must match, or what you see isn't what you get).
    // Video uses 16:9 instead, matching what's actually being recorded.
    private val photoResolutionSelector = ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
        .build()
    private val videoResolutionSelector = ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_16_9, AspectRatioStrategy.FALLBACK_RULE_AUTO))
        .build()

    /**
     * Only one of {ImageCapture, VideoCapture} is bound at a time alongside
     * Preview — binding all three concurrently risks exceeding the max
     * concurrent surface count on lower-tier hardware, so the session is
     * rebuilt per CaptureMode instead.
     */
    suspend fun bindToLifecycle(
        lifecycleOwner: LifecycleOwner,
        lens: Lens = Lens.MAIN,
        mode: CaptureMode = CaptureMode.PHOTO,
        flashMode: FlashMode = FlashMode.OFF,
        surfaceProvider: Preview.SurfaceProvider? = null
    ) {
        val provider = cameraProvider ?: ProcessCameraProvider.awaitInstance(context).also { cameraProvider = it }

        val preview = Preview.Builder()
            .also { IspTuning.applyToPreview(it) }
            .setResolutionSelector(if (mode == CaptureMode.VIDEO) videoResolutionSelector else photoResolutionSelector)
            .build()
            .also { it.surfaceProvider = surfaceProvider }

        provider.unbindAll()

        if (mode == CaptureMode.VIDEO) {
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)))
                .build()
            val newVideoCapture = VideoCapture.withOutput(recorder)

            val camera = provider.bindToLifecycle(lifecycleOwner, lens.toCameraSelector(), preview, newVideoCapture)
            videoCapture = newVideoCapture
            imageCapture = null

            Log.i(TAG, "Camera session opened (video) — lens=$lens, cameraId=${camera.cameraInfo}")
        } else {
            val newImageCapture = ImageCapture.Builder()
                .also { IspTuning.applyToImageCapture(it) }
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setResolutionSelector(photoResolutionSelector)
                .build()
                .also { it.flashMode = flashMode.toCameraXFlashMode() }

            val camera = provider.bindToLifecycle(lifecycleOwner, lens.toCameraSelector(), preview, newImageCapture)
            imageCapture = newImageCapture
            videoCapture = null

            Log.i(TAG, "Camera session opened (photo) — lens=$lens, flash=$flashMode, cameraId=${camera.cameraInfo}")
        }
    }

    /** Live flash toggle on the already-bound ImageCapture — no session rebind needed. */
    fun setFlashMode(mode: FlashMode) {
        imageCapture?.flashMode = mode.toCameraXFlashMode()
    }

    suspend fun capturePhoto(outputFileOptions: ImageCapture.OutputFileOptions): Uri =
        suspendCancellableCoroutine { continuation ->
            val capture = imageCapture
            if (capture == null) {
                continuation.resumeWithException(IllegalStateException("Camera not bound yet"))
                return@suspendCancellableCoroutine
            }
            capture.takePicture(
                outputFileOptions,
                ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                        val uri = output.savedUri
                        if (uri == null) {
                            continuation.resumeWithException(IllegalStateException("Capture succeeded but no Uri was returned"))
                        } else {
                            continuation.resume(uri)
                        }
                    }

                    override fun onError(exception: ImageCaptureException) {
                        continuation.resumeWithException(exception)
                    }
                }
            )
        }

    fun currentImageCapture(): ImageCapture? = imageCapture

    fun currentVideoCapture(): VideoCapture<Recorder>? = videoCapture

    private fun Lens.toCameraSelector(): CameraSelector = when (this) {
        Lens.FRONT -> CameraSelector.DEFAULT_FRONT_CAMERA
        else -> CameraSelector.DEFAULT_BACK_CAMERA
    }

    private fun FlashMode.toCameraXFlashMode(): Int = when (this) {
        FlashMode.OFF -> ImageCapture.FLASH_MODE_OFF
        FlashMode.ON -> ImageCapture.FLASH_MODE_ON
        FlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
    }
}
