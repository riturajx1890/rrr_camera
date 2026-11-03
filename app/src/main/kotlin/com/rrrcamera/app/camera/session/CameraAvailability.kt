package com.rrrcamera.app.camera.session

import android.content.Context
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Camera ids as they become free (CameraManager.AvailabilityCallback). After
 * another app took the camera, this is what lets the preview come back on its
 * own instead of waiting for a tap (doc 02 §3.3). Our own closes show up here
 * too; the state machine only acts on them while Interrupted.
 */
fun cameraAvailability(context: Context): Flow<String> = callbackFlow {
    val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val callback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) {
            trySend(cameraId)
        }
    }
    manager.registerAvailabilityCallback(callback, Handler(Looper.getMainLooper()))
    awaitClose { manager.unregisterAvailabilityCallback(callback) }
}
