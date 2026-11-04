package com.rrrcamera.app.domain.usecase

import android.graphics.Bitmap
import com.rrrcamera.app.camera.HdrSceneHeuristic
import com.rrrcamera.app.profiles.BaseFilter
import kotlin.coroutines.cancellation.CancellationException

private const val HEURISTIC_PROXY_SIZE = 160

/**
 * Backs HdrMode.AUTO: takes one plain frame first, inspects a small decode
 * of it with HdrSceneHeuristic, and only if the scene looks genuinely
 * high-dynamic-range takes a full CaptureHdrUseCase bracket instead.
 * Otherwise that frame becomes a normal photo (clean-up, super-res, look).
 *
 * The check runs while the frames are being taken (a 160 px decode, tens of
 * ms), because its answer decides which frames to take. Nothing is saved
 * until the chosen shot is processed, so a dropped trial frame never
 * reaches the gallery.
 *
 * Real cost, not hidden: an HDR scene takes the HDR bracket PLUS the trial
 * frame — there's no second live stream to analyse the scene before the
 * shutter press.
 */
class CaptureAutoHdrUseCase(
    private val capturePhotoUseCase: CapturePhotoUseCase,
    private val captureHdrUseCase: CaptureHdrUseCase
) {
    suspend fun acquire(filter: BaseFilter?): PendingShot {
        val trial = capturePhotoUseCase.captureTrialFrame()
        val looksHdr = try {
            HdrSceneHeuristic.looksHighDynamicRange(proxyPixels(trial))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        return if (looksHdr) captureHdrUseCase.acquire(filter) else capturePhotoUseCase.shotFrom(trial, filter)
    }

    suspend operator fun invoke(filter: BaseFilter?): Result<CaptureOutcome> = runCatching { acquire(filter).process() }

    private suspend fun proxyPixels(jpeg: ByteArray): IntArray {
        val original = decodeFrameProxy(jpeg, minShortSide = HEURISTIC_PROXY_SIZE)
        val proxy = Bitmap.createScaledBitmap(original, HEURISTIC_PROXY_SIZE, HEURISTIC_PROXY_SIZE, true)
        if (proxy !== original) original.recycle()
        val pixels = IntArray(HEURISTIC_PROXY_SIZE * HEURISTIC_PROXY_SIZE)
        proxy.getPixels(pixels, 0, HEURISTIC_PROXY_SIZE, 0, 0, HEURISTIC_PROXY_SIZE, HEURISTIC_PROXY_SIZE)
        proxy.recycle()
        return pixels
    }
}
