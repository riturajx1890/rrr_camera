package com.rrrcamera.app.core.utils

import android.app.ActivityManager
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager

enum class DeviceTier { LOW, MID, HIGH }

object DeviceCapability {

    fun ramTier(context: Context): DeviceTier {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        val totalRamGb = memoryInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
        return when {
            totalRamGb >= 8.0 -> DeviceTier.HIGH
            totalRamGb >= 4.0 -> DeviceTier.MID
            else -> DeviceTier.LOW
        }
    }

    fun cpuTier(): DeviceTier {
        val cores = Runtime.getRuntime().availableProcessors()
        return when {
            cores >= 8 -> DeviceTier.HIGH
            cores >= 6 -> DeviceTier.MID
            else -> DeviceTier.LOW
        }
    }

    /** The device is only as capable as its weakest resource. */
    fun overallTier(context: Context): DeviceTier =
        minOf(ramTier(context), cpuTier())

    fun maxBackSensorMegapixels(context: Context): Double {
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = backCameraId(cameraManager) ?: return 0.0
        val characteristics = cameraManager.getCameraCharacteristics(cameraId)
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val maxSize = map?.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { it.width.toLong() * it.height }
            ?: return 0.0
        return (maxSize.width.toLong() * maxSize.height) / 1_000_000.0
    }

    private fun backCameraId(cameraManager: CameraManager): String? =
        cameraManager.cameraIdList.firstOrNull { id ->
            cameraManager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
}
