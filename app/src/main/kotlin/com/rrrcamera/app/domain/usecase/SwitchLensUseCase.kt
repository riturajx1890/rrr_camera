package com.rrrcamera.app.domain.usecase

import com.rrrcamera.app.data.model.Lens
import com.rrrcamera.app.data.repository.CameraRepository

/**
 * Front/back toggle only for now — WIDE/TELEPHOTO/MACRO need physical camera
 * ID selection, which lands in the Zoom phase (Step 29-30).
 */
class SwitchLensUseCase(private val cameraRepository: CameraRepository) {
    operator fun invoke() {
        val current = cameraRepository.config.value.lens
        val next = if (current == Lens.FRONT) Lens.MAIN else Lens.FRONT
        cameraRepository.switchLens(next)
    }
}
