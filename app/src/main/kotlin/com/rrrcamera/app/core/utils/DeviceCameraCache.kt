package com.rrrcamera.app.core.utils

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Log
import com.rrrcamera.app.camera.LensDetector
import com.rrrcamera.app.camera.PhysicalLens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

private const val TAG = "DeviceCameraCache"

/**
 * Camera enumeration is real, measurable work — CameraManager.
 * getCameraIdList(), and LensDetector's per-id probing (0-255 plus name
 * strings — see its own doc comment) — cheap per call, but without this it
 * all ran the first time a camera was actually opened, adding to the delay
 * before the first preview frame. AppContainer calls [warm] at process start
 * and the splash screen stays up until it's done, so CameraEngine reads an
 * already-computed result off the critical path.
 *
 * No CameraX means no async ProcessCameraProvider step anymore — everything
 * here is a direct, synchronous CameraManager call, just moved off the main
 * thread via Dispatchers.IO.
 */
object DeviceCameraCache {
    /** Total logical camera count reported by Camera2's public enumeration (front + back + any others) — cameraManager.getCameraIdList().size. */
    var cameraCount: Int? = null
        private set

    /** Every independently-openable back-facing lens on this device — see LensDetector. Empty until [warm] runs (or if detection fails). */
    var backLenses: List<PhysicalLens> = emptyList()
        private set

    /** The first front-facing camera, if any. Null until [warm] runs. */
    var frontCameraId: String? = null
        private set

    /** False until [warm] finishes. The splash waits on it, and the camera repository recomputes its session config when it flips. */
    private val _warmed = MutableStateFlow(false)
    val warmed: StateFlow<Boolean> = _warmed.asStateFlow()

    suspend fun warm(context: Context) = withContext(Dispatchers.IO) {
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        cameraCount = runCatching { cameraManager.cameraIdList.size }.getOrNull()
        backLenses = runCatching { LensDetector.detectBackLenses(context) }.getOrDefault(emptyList())
        frontCameraId = runCatching {
            cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            }
        }.getOrNull()

        Log.d(TAG, "warmed: cameraCount=$cameraCount, backLenses=$backLenses")
        _warmed.value = true
    }
}
