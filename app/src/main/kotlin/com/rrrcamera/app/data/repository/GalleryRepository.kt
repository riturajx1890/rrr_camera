package com.rrrcamera.app.data.repository

import android.net.Uri
import androidx.camera.core.ImageCapture
import com.rrrcamera.app.data.model.MediaItem

interface GalleryRepository {
    fun createPhotoOutputOptions(displayName: String): ImageCapture.OutputFileOptions
    suspend fun readPhoto(uri: Uri): MediaItem.Photo
    suspend fun readVideo(uri: Uri): MediaItem.Video
}
