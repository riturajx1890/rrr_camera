package com.rrrcamera.app.domain.usecase

import androidx.camera.video.VideoRecordEvent
import com.rrrcamera.app.data.repository.CameraRepository

class RecordVideoUseCase(private val cameraRepository: CameraRepository) {

    fun start(onEvent: (VideoRecordEvent) -> Unit) {
        val displayName = "RRR_${System.currentTimeMillis()}"
        cameraRepository.startVideoRecording(displayName, onEvent)
    }

    fun stop() {
        cameraRepository.stopVideoRecording()
    }
}
