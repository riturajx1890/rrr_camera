package com.rrrcamera.app.camera.session

import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraDevice

/** An open that failed for a known reason; the engine throws it so the controller can pick a policy. */
class CameraOpenException(val failure: CameraFailure, message: String, cause: Throwable? = null) : Exception(message, cause)

/** Maps whatever an open threw to the error policy's categories (doc 02 §3.3). */
fun cameraFailureOf(error: Throwable): CameraFailure = when (error) {
    is CameraOpenException -> error.failure
    is SecurityException -> CameraFailure.PERMISSION
    is CameraAccessException -> when (error.reason) {
        CameraAccessException.CAMERA_IN_USE, CameraAccessException.CAMERA_DISCONNECTED -> CameraFailure.IN_USE
        CameraAccessException.MAX_CAMERAS_IN_USE -> CameraFailure.MAX_IN_USE
        CameraAccessException.CAMERA_DISABLED -> CameraFailure.DISABLED
        CameraAccessException.CAMERA_ERROR -> CameraFailure.DEVICE
        else -> CameraFailure.OTHER
    }
    else -> CameraFailure.OTHER
}

/** CameraDevice.StateCallback.onError codes. */
fun stateCallbackFailure(error: Int): CameraFailure = when (error) {
    CameraDevice.StateCallback.ERROR_CAMERA_IN_USE -> CameraFailure.IN_USE
    CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE -> CameraFailure.MAX_IN_USE
    CameraDevice.StateCallback.ERROR_CAMERA_DISABLED -> CameraFailure.DISABLED
    CameraDevice.StateCallback.ERROR_CAMERA_DEVICE, CameraDevice.StateCallback.ERROR_CAMERA_SERVICE -> CameraFailure.DEVICE
    else -> CameraFailure.OTHER
}
