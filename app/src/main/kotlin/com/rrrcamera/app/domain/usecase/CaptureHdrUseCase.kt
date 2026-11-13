package com.rrrcamera.app.domain.usecase

import com.rrrcamera.app.camera.HdrMerge
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.profiles.BaseFilter

// ±2 EV around the metered exposure (design doc 03 §3.2.2).
private const val BRACKET_EV = 2f

/**
 * Exposure bracketing + classical exposure fusion (see HdrMerge): three
 * frames of the same scene at under / normal / over exposure, blended into
 * one higher-dynamic-range photo.
 *
 * The camera picks how to bracket (CameraEngine.captureBracket): one
 * manual-exposure burst where the sensor allows it, otherwise AE
 * compensation one frame at a time, each taken once AE has settled there —
 * no fixed waits. A scene the sensor can't bracket usefully comes back as a
 * single frame and is saved as a plain shot.
 *
 * The brackets stay in memory as JPEG bytes and are never saved; only the
 * fused photo is, with the normal frame's EXIF.
 */
class CaptureHdrUseCase(
    private val cameraRepository: CameraRepository,
    private val galleryRepository: GalleryRepository
) {
    suspend fun acquire(filter: BaseFilter? = null): PendingShot {
        val quality = cameraRepository.config.value.jpegQuality
        val displayName = "RRR_HDR_${System.currentTimeMillis()}"
        val frames = cameraRepository.captureBracket(BRACKET_EV)

        if (frames.size < 3) {
            val normal = frames.first()
            return PendingShot(normal.size.toLong()) { CaptureOutcome(galleryRepository.saveWithLook(displayName, normal, filter, quality)) }
        }
        val (underJpeg, normalJpeg, overJpeg) = frames

        return PendingShot(heldBytes(frames)) {
            // If decoding or fusing fails (an OutOfMemoryError holding 3
            // full-resolution frames at once was a real cause on-device), the
            // normal frame is saved — better than losing the shot.
            val fused = stageOrNull("HDR fuse", needsBytes = HDR_FUSE_BYTES_PER_PIXEL * jpegPixels(normalJpeg)) {
                val decoded = listOf(underJpeg, normalJpeg, overJpeg).map { decodeFrame(it) }
                try {
                    HdrMerge.fuse(decoded)
                } finally {
                    decoded.forEach { it.recycle() }
                }
            }
            val photo = if (fused != null) {
                galleryRepository.saveProcessed(displayName, applyLook(fused, filter), exifSource = normalJpeg, jpegQuality = quality)
            } else {
                galleryRepository.saveWithLook(displayName, normalJpeg, filter, quality)
            }
            CaptureOutcome(photo)
        }
    }

    suspend operator fun invoke(filter: BaseFilter? = null): Result<CaptureOutcome> = runCatching { acquire(filter).process() }
}
