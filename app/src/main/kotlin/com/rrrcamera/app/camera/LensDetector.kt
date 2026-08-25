package com.rrrcamera.app.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Log
import kotlin.math.roundToInt

private const val TAG = "LensDetector"

/** One independently-openable back camera: its raw Camera2 id, and its zoom ratio relative to the device's main lens. */
data class PhysicalLens(val cameraId: String, val zoomRatio: Float)

private data class CamInfo(val id: String, val equivFocalLengthMm: Float, val megapixels: Long)

/**
 * Real per-device physical back lenses, found by directly probing Camera2 —
 * NOT by trusting CameraManager.getCameraIdList() alone.
 *
 * Why this exists: many OEMs (confirmed on a real Vivo device via `adb shell
 * dumpsys media.camera`, which reported "Number of camera devices: 5" against
 * "Number of normal camera devices: 2") deliberately hide their ultra-wide/
 * telephoto camera ids from the public enumeration — only their own
 * first-party stock camera app (which holds the signature-only SYSTEM_CAMERA
 * permission) can see them there. A prior version of this detector trusted
 * getCameraIdList() (directly, or via CameraX's getAvailableCameraInfos(),
 * which is itself built from the same list) and found nothing beyond the
 * single visible lens on exactly this kind of device.
 *
 * The fix, ported from this project's sibling Flutter app's already-working,
 * device-tested Camera2 engine: the HIDING only blocks the "give me the
 * list" call — CameraManager.getCameraCharacteristics(id) (and
 * CameraManager.openCamera(id, ...)) still work for a hidden id if the exact
 * id string is already known. So instead of trusting the list, every id
 * 0-255 (plus common vendor name strings some OEMs use instead of numbers)
 * is probed directly, catching failures for ids that don't exist.
 */
object LensDetector {

    fun detectBackLenses(context: Context): List<PhysicalLens> {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val backCams = mutableListOf<CamInfo>()

        val candidateIds = manager.cameraIdList.toMutableSet()
        for (i in 0..255) candidateIds.add(i.toString())
        listOf("tele", "telephoto", "uw", "ultrawide", "wide", "macro").forEach { candidateIds.add(it) }

        for (id in candidateIds) {
            runCatching { probeBackCamera(manager, id) }.getOrNull()?.let { backCams += it }
        }
        Log.d(TAG, "probed back cameras: ${backCams.map { "${it.id}:${it.equivFocalLengthMm}mm-eq,${it.megapixels}MP" }}")

        if (android.os.Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && backCams.isNotEmpty()) {
            // Some devices (Samsung, Pixel) instead group UW/tele as physical
            // sub-cameras of one logical id rather than separate top-level
            // ids — those wouldn't be found by ID probing alone, since their
            // physical ids aren't independently openable/guessable the same
            // way. Fold in whichever physical children the best-so-far main
            // candidate reports.
            val provisionalMain = backCams.maxByOrNull { it.megapixels }
            if (provisionalMain != null) {
                runCatching {
                    val mainCharacteristics = manager.getCameraCharacteristics(provisionalMain.id)
                    for (physicalId in mainCharacteristics.physicalCameraIds) {
                        if (backCams.none { it.id == physicalId }) {
                            runCatching { probeBackCamera(manager, physicalId) }.getOrNull()?.let { backCams += it }
                        }
                    }
                }
            }
        }

        if (backCams.isEmpty()) return listOf(PhysicalLens(cameraId = "0", zoomRatio = 1f))

        // The highest-megapixel sensor is treated as the 1.0x/main lens —
        // real phones consistently put their highest-resolution sensor on
        // the main lens; focal length alone isn't a reliable anchor across
        // OEMs (some report a UW's focal length as the smallest, but a
        // handful of budget devices are the reverse).
        val mainCam = backCams.maxByOrNull { it.megapixels } ?: backCams.first()
        val referenceFocalLength = mainCam.equivFocalLengthMm

        val usedZooms = mutableSetOf<Float>()
        val result = mutableListOf<PhysicalLens>()
        for (cam in backCams.sortedBy { it.equivFocalLengthMm }) {
            val zoom = roundToMarketingZoom(cam.equivFocalLengthMm / referenceFocalLength)
            if (usedZooms.add(zoom)) {
                result += PhysicalLens(cam.id, zoom)
            }
        }
        return result.sortedBy { it.zoomRatio }
    }

    /** The lens whose own anchor ratio is the closest-without-exceeding [ratio] — e.g. for lenses at [0.6, 1.0, 2.0] and ratio=1.5, picks the 1.0 (main) lens, which then digitally zooms within its own range up to 1.5x. */
    fun bestLensFor(ratio: Float, lenses: List<PhysicalLens>): PhysicalLens? {
        if (lenses.isEmpty()) return null
        val sorted = lenses.sortedBy { it.zoomRatio }
        return sorted.lastOrNull { it.zoomRatio <= ratio + 0.001f } ?: sorted.first()
    }

    /** Real CameraCharacteristics for [id] if it exists, filtered to back-facing, backward-compatible (normal photo) cameras with a real sensor — null for anything else (front cameras, unreachable probe ids, depth/mono auxiliary sensors). */
    private fun probeBackCamera(manager: CameraManager, id: String): CamInfo? {
        val characteristics = manager.getCameraCharacteristics(id)
        if (characteristics.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT) return null

        val capabilities = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        if (!capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)) return null

        val focalLength = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 4.7f
        val sensorSize = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val cropFactor = if (sensorSize != null && sensorSize.width > 0f) {
            // 43.266mm = the diagonal of a full-frame/135-format sensor —
            // same reference used elsewhere in this app to compute a
            // 35mm-equivalent focal length across differently-sized sensors.
            43.266 / Math.hypot(sensorSize.width.toDouble(), sensorSize.height.toDouble())
        } else {
            5.0
        }
        val equivFocalLength = focalLength * cropFactor.toFloat()

        val pixelArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val megapixels = if (pixelArray != null) pixelArray.width.toLong() * pixelArray.height / 1_000_000L else 0L
        // Filters out garbage macro/depth-only auxiliary sensors, which
        // aren't meant to be selected as a normal photo lens.
        if (megapixels < 4L) return null

        return CamInfo(id, equivFocalLength, megapixels)
    }

    /** Snaps a raw focal-length ratio to the nearest common marketing zoom label (0.6x/1x/1.5x/2x/3x/4x/...) — real per-lens ratios are rarely round numbers. */
    private fun roundToMarketingZoom(z: Float): Float = when {
        z < 0.75f -> 0.6f
        z < 1.2f -> 1.0f
        z < 1.75f -> 1.5f
        z < 2.5f -> 2.0f
        z < 3.5f -> 3.0f
        z < 4.5f -> 4.0f
        else -> z.roundToInt().toFloat()
    }
}
