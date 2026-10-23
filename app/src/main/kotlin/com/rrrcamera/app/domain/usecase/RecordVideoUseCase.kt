package com.rrrcamera.app.domain.usecase

import com.rrrcamera.app.camera.RecordingEvent
import com.rrrcamera.app.camera.RecordingResult
import com.rrrcamera.app.data.repository.CameraRepository
import kotlinx.coroutines.flow.StateFlow

class RecordVideoUseCase(private val cameraRepository: CameraRepository) {
    val isRecording: StateFlow<Boolean> get() = cameraRepository.isRecording
    val results: StateFlow<RecordingEvent?> get() = cameraRepository.recordingResults

    suspend fun start(): Result<Unit> = cameraRepository.startVideoRecording()
    suspend fun stop(): Result<RecordingResult> = cameraRepository.stopVideoRecording()
}
