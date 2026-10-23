package com.rrrcamera.app.domain.usecase

import android.net.Uri
import com.rrrcamera.app.data.model.SceneType
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.ml.SceneClassifier
import com.rrrcamera.app.ml.SegmentationEngine
import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs scene detection against an already-captured photo, not a
 * continuous live-preview analysis. CameraEngine deliberately never binds
 * more than Preview + one of {ImageCapture, VideoCapture} at once, to stay
 * within lower-tier hardware's concurrent-surface limits — a third
 * always-on ImageAnalysis use case for live scene detection would risk
 * exactly that. Detecting on the just-captured photo instead means a
 * suggestion surfaces for the *next* shot, not predictively before the
 * current one — a real, honest trade-off, not the continuous "point the
 * camera and see it detect live" behavior the plan's wording implied.
 */
class DetectSceneUseCase(
    private val galleryRepository: GalleryRepository,
    private val segmentationEngine: SegmentationEngine,
    private val sceneClassifier: SceneClassifier
) {
    suspend operator fun invoke(uri: Uri): SceneType = try {
        // The models take 256/224 px — decode at an inSampleSize near that,
        // not the full 16 MP (~64 MB) after every shot (design doc 03 P9).
        val bitmap = galleryRepository.readPhotoBitmap(uri, minShortSide = PROXY_SHORT_SIDE)
        try {
            val mask = segmentationEngine.segment(bitmap)
            val personCoverage = mask.count { it > 0.5f }.toFloat() / mask.size
            sceneClassifier.detectScene(bitmap, personCoverage)
        } finally {
            bitmap.recycle()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        SceneType.NONE
    }

    private companion object {
        const val PROXY_SHORT_SIDE = 256
    }
}
