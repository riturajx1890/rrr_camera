package com.rrrcamera.app.domain.usecase

import com.rrrcamera.app.camera.FilterRenderer
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.ml.SuperResEngine
import com.rrrcamera.app.profiles.BaseFilter
import kotlin.math.abs

/**
 * [superResEngine] is nullable and tier-gated the same way NightDenoiser is
 * (see MainActivity) — only constructed for MID/HIGH tier devices, since
 * per-tile super-resolution is real extra work at capture time.
 *
 * Only runs when the current shot is genuinely a plain digital crop with no
 * matching physical lens (see [isPureDigitalZoom] / Step 33's
 * LensCrossoverDetector) — a zoom ratio that lands on a real physical lens
 * is already optical detail, so re-upscaling it would be redundant work for
 * no visible gain.
 */
class CapturePhotoUseCase(
    private val cameraRepository: CameraRepository,
    private val galleryRepository: GalleryRepository,
    private val superResEngine: SuperResEngine?
) {
    suspend operator fun invoke(filter: BaseFilter?): Result<MediaItem.Photo> {
        val displayName = "RRR_${System.currentTimeMillis()}"
        val config = cameraRepository.config.value
        val activeSuperRes = superResEngine.takeIf { isPureDigitalZoom(config) }

        return cameraRepository.capturePhoto(displayName).mapCatching { uri ->
            if (activeSuperRes != null || filter != null) {
                val exifOrientation = galleryRepository.readExifOrientation(uri)
                var bitmap = galleryRepository.readPhotoBitmap(uri)
                if (activeSuperRes != null) {
                    bitmap = activeSuperRes.upscale(bitmap)
                }
                if (filter != null) {
                    bitmap = FilterRenderer.render(bitmap, filter.profile)
                }
                galleryRepository.overwritePhoto(uri, bitmap, exifOrientation, config.jpegQuality)
            }
            galleryRepository.readPhoto(uri)
        }
    }

    private fun isPureDigitalZoom(config: CameraConfig): Boolean {
        if (config.zoomRatio <= 1.05f) return false
        return config.availableZoomRatios.none { abs(it - config.zoomRatio) < 0.05f }
    }
}
