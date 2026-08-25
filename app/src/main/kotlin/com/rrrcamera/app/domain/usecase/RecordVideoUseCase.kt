package com.rrrcamera.app.domain.usecase

import android.net.Uri
import com.rrrcamera.app.data.repository.CameraRepository

class RecordVideoUseCase(private val cameraRepository: CameraRepository) {
    suspend fun start(): Result<Unit> = cameraRepository.startVideoRecording()
    suspend fun stop(): Result<Uri?> = cameraRepository.stopVideoRecording()
}
