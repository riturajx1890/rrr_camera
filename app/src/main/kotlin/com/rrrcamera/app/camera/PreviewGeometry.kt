package com.rrrcamera.app.camera

import kotlin.math.abs
import kotlin.math.roundToInt

/** Preview aspect (long side / short side) per mode: stills are 4:3, every recording size is 16:9. */
internal const val PHOTO_PREVIEW_RATIO = 4f / 3f
internal const val VIDEO_PREVIEW_RATIO = 16f / 9f

internal data class PixelSize(val width: Int, val height: Int)

/** A rectangle as fractions (0..1) of the sensor's active array. */
internal data class NormalizedRect(val left: Float, val top: Float, val width: Float, val height: Float)

/**
 * Picks the SurfaceTexture size for the preview: the aspect closest to
 * [targetRatio] within a sane bound, the largest such size on a tie. The
 * preview used to be 4:3 in every mode, so in Video it showed a taller area
 * than the 16:9 clip actually recorded.
 */
internal fun choosePreviewSize(
    candidates: List<PixelSize>,
    targetRatio: Float,
    maxWidth: Int = 1920,
    maxHeight: Int = 1080,
    minWidth: Int = 640
): PixelSize? =
    candidates
        .filter { it.width in minWidth..maxWidth && it.height <= maxHeight && it.height > 0 }
        .minWithOrNull(
            // Rounded so 1440x1080 and 1600x1200 count as the same 4:3 and area decides.
            compareBy<PixelSize> { (abs(it.width.toFloat() / it.height - targetRatio) * 1000).roundToInt() }
                .thenByDescending { it.width.toLong() * it.height }
        )

/**
 * The part of the sensor a preview buffer of [bufferWidth]x[bufferHeight]
 * shows: the HAL center-crops the active array to the buffer's aspect. A 16:9
 * buffer from a 4:3 sensor keeps the full width and 75% of the height. Used
 * to map a tap on the preview to the sensor point the user actually sees.
 * All sizes landscape (long side first), as Camera2 reports them.
 */
internal fun previewSensorCrop(sensorWidth: Int, sensorHeight: Int, bufferWidth: Int, bufferHeight: Int): NormalizedRect {
    if (sensorWidth <= 0 || sensorHeight <= 0 || bufferWidth <= 0 || bufferHeight <= 0) return NormalizedRect(0f, 0f, 1f, 1f)
    val sensorAspect = sensorWidth.toFloat() / sensorHeight
    val bufferAspect = bufferWidth.toFloat() / bufferHeight
    return if (bufferAspect >= sensorAspect) {
        val height = sensorAspect / bufferAspect
        NormalizedRect(0f, (1f - height) / 2f, 1f, height)
    } else {
        val width = bufferAspect / sensorAspect
        NormalizedRect((1f - width) / 2f, 0f, width, 1f)
    }
}
