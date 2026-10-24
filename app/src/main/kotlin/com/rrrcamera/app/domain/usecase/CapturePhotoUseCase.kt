package com.rrrcamera.app.domain.usecase

import android.graphics.Bitmap
import android.net.Uri
import com.rrrcamera.app.camera.CleanPhoto
import com.rrrcamera.app.camera.FilterRenderer
import com.rrrcamera.app.camera.ZoomMath
import com.rrrcamera.app.camera.superResApplies
import com.rrrcamera.app.core.utils.DeviceCameraCache
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.Lens
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.ml.SuperResEngine
import com.rrrcamera.app.profiles.BaseFilter
import com.rrrcamera.app.profiles.main.MainProfile

/**
 * [superResEngine] is nullable and tier-gated the same way NightDenoiser is
 * (see MainActivity) — only constructed for MID/HIGH tier devices, since
 * per-tile super-resolution is real extra work at capture time.
 *
 * Only runs when the shot is a digital crop of at least
 * SUPER_RES_MIN_DIGITAL_ZOOM of the lens that's open: SuperResEngine always
 * outputs 1600x1200, so below that the crop already has more real pixels
 * and upscaling could only lower the resolution (design doc 03 §3.3). A
 * zoom ratio that lands on a real physical lens is optical detail and
 * never qualifies.
 */
class CapturePhotoUseCase(
    private val cameraRepository: CameraRepository,
    private val galleryRepository: GalleryRepository,
    private val superResEngine: SuperResEngine?
) {
    suspend operator fun invoke(filter: BaseFilter?): Result<MediaItem.Photo> = runCatching {
        galleryRepository.publishOrDiscard(capturePending(filter))
    }

    /**
     * Captures and processes one photo but leaves it pending (invisible).
     * The caller must publish or delete the returned Uri — CaptureAutoHdrUseCase
     * uses this so its trial shot never shows up in the gallery.
     */
    suspend fun capturePending(filter: BaseFilter?): Uri {
        val displayName = "RRR_${System.currentTimeMillis()}"
        val config = cameraRepository.config.value
        val activeSuperRes = superResEngine.takeIf { superResApplies(digitalZoom(config)) }
        // Main is the default "no look" choice: its 0.85 black-contrast tweak
        // only flattened the camera's own rendering (owner decision 2026-10-24).
        val renderFilter = filter?.takeUnless { it.id == MainProfile.id }

        // Every photo gets the clean-up (CleanPhoto: denoise + mid-tone lift)
        // on the decoded frame, before its one encode — on the vivo the stock
        // camera's photos were ~9× cleaner in the shadows and brighter, with
        // the same real detail (owner decision 2026-10-24: single-frame
        // denoise). The camera's EXIF is kept.
        val clean: suspend (Bitmap) -> Bitmap = { photo -> stageOrNull("clean") { CleanPhoto.apply(photo) } ?: photo }
        if (activeSuperRes == null && renderFilter == null) {
            return cameraRepository.capturePendingPhoto(displayName, clean).getOrThrow()
        }

        val uri = cameraRepository.capturePendingPhoto(displayName, clean).getOrThrow()
        try {
            val exifOrientation = galleryRepository.readExifOrientation(uri)
            var bitmap = galleryRepository.readPhotoBitmap(uri)
            if (activeSuperRes != null) {
                stageOrNull("super-res") { activeSuperRes.upscale(bitmap) }?.let { upscaled ->
                    bitmap.recycle()
                    bitmap = upscaled
                }
            }
            if (renderFilter != null) {
                stageOrNull("filter ${renderFilter.id}") { FilterRenderer.render(bitmap, renderFilter.profile) }?.let { filtered ->
                    if (filtered !== bitmap) bitmap.recycle()
                    bitmap = filtered
                }
            }
            galleryRepository.overwritePhoto(uri, bitmap, exifOrientation, config.jpegQuality)
            bitmap.recycle()
            return uri
        } catch (e: Throwable) {
            galleryRepository.discard(uri)
            throw e
        }
    }

    /** How far the shot is cropped beyond the physical lens that's open (1 = no digital zoom). */
    private fun digitalZoom(config: CameraConfig): Float {
        if (config.lens == Lens.FRONT) return 1f
        return ZoomMath.relativeZoom(config.zoomRatio, ZoomMath.lensRatio(config.activeCameraId, DeviceCameraCache.backLenses))
    }
}
