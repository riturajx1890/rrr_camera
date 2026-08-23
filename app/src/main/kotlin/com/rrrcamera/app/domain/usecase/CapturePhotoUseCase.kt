package com.rrrcamera.app.domain.usecase

import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.data.repository.GalleryRepository

class CapturePhotoUseCase(
    private val cameraRepository: CameraRepository,
    private val galleryRepository: GalleryRepository
) {
    suspend operator fun invoke(): Result<MediaItem.Photo> {
        val displayName = "RRR_${System.currentTimeMillis()}"
        val outputOptions = galleryRepository.createPhotoOutputOptions(displayName)
        return cameraRepository.capturePhoto(outputOptions).map { uri ->
            galleryRepository.readPhoto(uri)
        }
    }
}
