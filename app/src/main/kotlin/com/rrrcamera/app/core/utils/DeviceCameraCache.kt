package com.rrrcamera.app.core.utils

import android.content.Context
import android.os.Build
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraExtensionCharacteristics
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

        cameraExtensions = probeExtensions(cameraManager)

        Log.d(TAG, "warmed: cameraCount=$cameraCount, backLenses=$backLenses")
        Log.i(TAG, "camera extensions (vendor Night/HDR/Bokeh/Auto): $cameraExtensions")
        _warmed.value = true
    }

    /**
     * Vendor processing each camera offers through Camera2 extensions
     * (CameraExtensionCharacteristics, API 31+), by camera id — image-quality
     * plan U-Ext.1. Empty below API 31 or when the phone exposes none.
     */
    var cameraExtensions: Map<String, List<String>> = emptyMap()
        private set

    private fun probeExtensions(manager: CameraManager): Map<String, List<String>> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptyMap()
        return runCatching {
            manager.cameraIdList.associateWith { id ->
                manager.getCameraExtensionCharacteristics(id).supportedExtensions.map(::extensionName)
            }.filterValues { it.isNotEmpty() }
        }.getOrDefault(emptyMap())
    }

    private fun extensionName(extension: Int): String = when (extension) {
        CameraExtensionCharacteristics.EXTENSION_AUTOMATIC -> "AUTOMATIC"
        CameraExtensionCharacteristics.EXTENSION_BOKEH -> "BOKEH"
        CameraExtensionCharacteristics.EXTENSION_HDR -> "HDR"
        CameraExtensionCharacteristics.EXTENSION_NIGHT -> "NIGHT"
        CameraExtensionCharacteristics.EXTENSION_FACE_RETOUCH -> "FACE_RETOUCH"
        else -> "EXT_$extension"
    }
}
