package com.rrrcamera.app.viewmodel

import android.util.Log
import androidx.camera.video.VideoRecordEvent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.domain.usecase.RecordVideoUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val TAG = "VideoViewModel"
private const val NANOS_PER_MILLI = 1_000_000L

class VideoViewModel(
    private val recordVideoUseCase: RecordVideoUseCase,
    private val galleryRepository: GalleryRepository
) : ViewModel() {

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordingDurationMillis = MutableStateFlow(0L)
    val recordingDurationMillis: StateFlow<Long> = _recordingDurationMillis.asStateFlow()

    private val _lastRecordedVideo = MutableStateFlow<MediaItem.Video?>(null)
    val lastRecordedVideo: StateFlow<MediaItem.Video?> = _lastRecordedVideo.asStateFlow()

    fun startRecording() {
        if (_isRecording.value) return
        recordVideoUseCase.start(::onRecordEvent)
    }

    fun stopRecording() {
        recordVideoUseCase.stop()
    }

    private fun onRecordEvent(event: VideoRecordEvent) {
        when (event) {
            is VideoRecordEvent.Start -> _isRecording.value = true
            is VideoRecordEvent.Status -> {
                _recordingDurationMillis.value = event.recordingStats.recordedDurationNanos / NANOS_PER_MILLI
            }
            is VideoRecordEvent.Finalize -> {
                _isRecording.value = false
                _recordingDurationMillis.value = 0L
                if (event.hasError()) {
                    Log.e(TAG, "Recording finalized with error code ${event.error}", event.cause)
                } else {
                    viewModelScope.launch {
                        _lastRecordedVideo.value = galleryRepository.readVideo(event.outputResults.outputUri)
                    }
                }
            }
            else -> Unit
        }
    }
}
