package com.rrrcamera.app.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.domain.usecase.RecordVideoUseCase
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "VideoViewModel"
private const val TICK_MILLIS = 200L

/**
 * Raw MediaRecorder has no CameraX-VideoRecordEvent-style periodic Status
 * callback, so the recording-duration display is driven by this
 * ViewModel's own ticker (started on a successful startRecording, cancelled
 * on stop) rather than relayed from the engine.
 */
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

    private var tickerJob: Job? = null

    fun startRecording() {
        if (_isRecording.value) return
        Log.d(TAG, "startRecording: requested")
        viewModelScope.launch {
            recordVideoUseCase.start()
                .onSuccess {
                    Log.i(TAG, "startRecording: started")
                    _isRecording.value = true
                    startTicker()
                }
                .onFailure { error -> Log.e(TAG, "startRecording: failed", error) }
        }
    }

    fun stopRecording() {
        if (!_isRecording.value) return
        Log.d(TAG, "stopRecording: requested")
        viewModelScope.launch {
            stopTicker()
            _isRecording.value = false
            _recordingDurationMillis.value = 0L
            recordVideoUseCase.stop()
                .onSuccess { uri ->
                    if (uri == null) {
                        Log.w(TAG, "stopRecording: clip too short to save")
                    } else {
                        Log.i(TAG, "stopRecording: saved to $uri")
                        _lastRecordedVideo.value = galleryRepository.readVideo(uri)
                    }
                }
                .onFailure { error -> Log.e(TAG, "stopRecording: failed", error) }
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = viewModelScope.launch {
            val start = System.currentTimeMillis()
            while (isActive) {
                _recordingDurationMillis.value = System.currentTimeMillis() - start
                delay(TICK_MILLIS)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }
}
