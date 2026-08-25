package com.rrrcamera.app.domain.usecase

import com.rrrcamera.app.data.model.Lens
import com.rrrcamera.app.data.repository.CameraRepository

/**
 * Front/back toggle only — WIDE/TELEPHOTO physical lens selection doesn't go
 * through here. It's driven by zoom ratio instead (see
 * CameraEngine.setZoomRatio + LensCrossoverDetector): on a logical
 * multi-camera back sensor, the camera HAL itself switches physical lenses
 * as the zoom ratio crosses the device's own boundaries, so there's no
 * separate "select WIDE/TELEPHOTO" action for this use case to perform.
 */
class SwitchLensUseCase(private val cameraRepository: CameraRepository) {
    operator fun invoke() {
        val current = cameraRepository.config.value.lens
        val next = if (current == Lens.FRONT) Lens.MAIN else Lens.FRONT
        cameraRepository.switchLens(next)
    }
}
