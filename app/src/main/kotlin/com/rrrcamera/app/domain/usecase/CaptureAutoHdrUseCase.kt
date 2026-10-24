package com.rrrcamera.app.domain.usecase

import android.graphics.Bitmap
import android.net.Uri
import com.rrrcamera.app.camera.HdrSceneHeuristic
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.profiles.BaseFilter
import kotlin.coroutines.cancellation.CancellationException

private const val HEURISTIC_PROXY_SIZE = 160

/**
 * Backs HdrMode.AUTO: takes one plain shot first (same path as HdrMode.OFF,
 * so filter/super-res still apply normally), inspects it with
 * HdrSceneHeuristic, and only if it looks like a genuinely high-dynamic-
 * range scene, discards that single shot and redoes the capture as a full
 * CaptureHdrUseCase bracket.
 *
 * The trial shot stays pending until the decision, so a discarded one is
 * never visible in the gallery.
 *
 * Real cost, not hidden: a flagged shot takes as long as a manual ON capture
 * PLUS the extra single shot it started with. There's no way to know in
 * advance without capturing something first — CameraEngine only ever binds
 * Preview + one of {ImageCapture, VideoCapture} (a real lower-tier-hardware
 * concurrent-surface constraint, see its own doc comment), so there's no
 * second live stream available to analyze the scene ahead of the shutter
 * press the way a dedicated ImageAnalysis use case could.
 */
class CaptureAutoHdrUseCase(
    private val capturePhotoUseCase: CapturePhotoUseCase,
    private val captureHdrUseCase: CaptureHdrUseCase,
    private val galleryRepository: GalleryRepository
) {
    suspend operator fun invoke(filter: BaseFilter?): Result<MediaItem.Photo> = runCatching {
        val pending = capturePhotoUseCase.capturePending(filter)

        val looksHdr = try {
            HdrSceneHeuristic.looksHighDynamicRange(readProxyPixels(pending))
        } catch (e: CancellationException) {
            galleryRepository.discard(pending)
            throw e
        } catch (e: Exception) {
            false
        }

        if (!looksHdr) return@runCatching galleryRepository.publishOrDiscard(pending)

        galleryRepository.discard(pending)
        captureHdrUseCase(filter).getOrThrow()
    }

    // inSampleSize decode: a 160 px proxy never needed the full 16 MP frame (~64 MB).
    private suspend fun readProxyPixels(uri: Uri): IntArray {
        val original = galleryRepository.readPhotoBitmap(uri, minShortSide = HEURISTIC_PROXY_SIZE)
        val proxy = Bitmap.createScaledBitmap(original, HEURISTIC_PROXY_SIZE, HEURISTIC_PROXY_SIZE, true)
        if (proxy !== original) original.recycle()
        val pixels = IntArray(HEURISTIC_PROXY_SIZE * HEURISTIC_PROXY_SIZE)
        proxy.getPixels(pixels, 0, HEURISTIC_PROXY_SIZE, 0, 0, HEURISTIC_PROXY_SIZE, HEURISTIC_PROXY_SIZE)
        proxy.recycle()
        return pixels
    }
}
