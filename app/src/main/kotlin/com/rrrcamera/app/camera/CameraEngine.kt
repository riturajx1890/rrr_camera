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
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.Lens
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

private const val TAG = "CameraEngine"

class CameraEngine(private val context: Context) {

    private var cameraProvider: ProcessCameraProvider? = null
    private var imageCapture: ImageCapture? = null

    // Without this, CameraX infers an aspect ratio from the SurfaceProvider's
    // view size — since our PreviewView spans the full screen, it was picking
    // something close to the device's native ~19.5:9 instead of the standard
    // 4:3 a camera viewfinder should use, so the preview looked stretched
    // full-screen instead of a boxed 4:3 area. Forcing it here fixes both
    // preview and capture (they must match, or what you see isn't what you get).
    private val resolutionSelector = ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
        .build()

    suspend fun bindToLifecycle(
        lifecycleOwner: LifecycleOwner,
        lens: Lens = Lens.MAIN,
        flashMode: FlashMode = FlashMode.OFF,
        surfaceProvider: Preview.SurfaceProvider? = null
    ) {
        val provider = cameraProvider ?: ProcessCameraProvider.awaitInstance(context).also { cameraProvider = it }

        val preview = Preview.Builder()
            .also { IspTuning.applyToPreview(it) }
            .setResolutionSelector(resolutionSelector)
            .build()
            .also { it.surfaceProvider = surfaceProvider }

        val newImageCapture = ImageCapture.Builder()
            .also { IspTuning.applyToImageCapture(it) }
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(resolutionSelector)
            .build()
            .also { it.flashMode = flashMode.toCameraXFlashMode() }

        provider.unbindAll()
        val camera = provider.bindToLifecycle(lifecycleOwner, lens.toCameraSelector(), preview, newImageCapture)
        imageCapture = newImageCapture

        Log.i(TAG, "Camera session opened — lens=$lens, flash=$flashMode, cameraId=${camera.cameraInfo}")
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
