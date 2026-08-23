package com.rrrcamera.app.viewmodel

import android.util.Log
import androidx.camera.core.Preview
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrrcamera.app.data.model.CameraConfig
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.CameraRepository
import com.rrrcamera.app.domain.usecase.CapturePhotoUseCase
import com.rrrcamera.app.domain.usecase.SwitchLensUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val TAG = "CameraViewModel"

class CameraViewModel(
    private val cameraRepository: CameraRepository,
    private val capturePhotoUseCase: CapturePhotoUseCase,
    private val switchLensUseCase: SwitchLensUseCase
) : ViewModel() {

    val config: StateFlow<CameraConfig> = cameraRepository.config

    private val _selectedMode = MutableStateFlow(CaptureMode.PHOTO)
    val selectedMode: StateFlow<CaptureMode> = _selectedMode.asStateFlow()

    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _gridEnabled = MutableStateFlow(false)
    val gridEnabled: StateFlow<Boolean> = _gridEnabled.asStateFlow()

    private val _lastCapturedPhoto = MutableStateFlow<MediaItem.Photo?>(null)
    val lastCapturedPhoto: StateFlow<MediaItem.Photo?> = _lastCapturedPhoto.asStateFlow()

    fun selectMode(mode: CaptureMode) {
        _selectedMode.value = mode
    }

    fun capturePhoto() {
        if (_isCapturing.value) return
        viewModelScope.launch {
            _isCapturing.value = true
            capturePhotoUseCase()
                .onSuccess { photo -> _lastCapturedPhoto.value = photo }
                .onFailure { error -> Log.e(TAG, "Photo capture failed", error) }
            _isCapturing.value = false
        }
    }

    fun startCamera(lifecycleOwner: LifecycleOwner, surfaceProvider: Preview.SurfaceProvider? = null) {
        viewModelScope.launch {
            runCatching {
                cameraRepository.bindPreview(lifecycleOwner, surfaceProvider)
            }.onFailure { error ->
                Log.e(TAG, "Failed to bind camera", error)
            }
        }
    }

    fun flipCamera() = switchLensUseCase()

    fun cycleFlashMode() {
        val next = when (cameraRepository.config.value.flashMode) {
            FlashMode.OFF -> FlashMode.AUTO
            FlashMode.AUTO -> FlashMode.ON
            FlashMode.ON -> FlashMode.OFF
        }
        cameraRepository.setFlashMode(next)
    }
}
