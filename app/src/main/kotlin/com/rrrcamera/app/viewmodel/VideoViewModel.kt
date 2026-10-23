package com.rrrcamera.app.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrrcamera.app.camera.RecordingResult
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.GalleryRepository
import com.rrrcamera.app.domain.usecase.RecordVideoUseCase
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "VideoViewModel"
private const val TICK_MILLIS = 200L

/**
 * Raw MediaRecorder has no CameraX-VideoRecordEvent-style periodic Status
 * callback, so the recording-duration display is driven by this
 * ViewModel's own ticker rather than relayed from the engine.
 *
 * "Recording" comes from the engine, not from this ViewModel: a recording
 * can also end by backgrounding, a lens change or another app taking the
 * camera (the engine saves the clip first), and a flag kept here used to
 * stay true forever after those.
 */
class VideoViewModel(
    private val recordVideoUseCase: RecordVideoUseCase,
    private val galleryRepository: GalleryRepository
) : ViewModel() {

    val isRecording: StateFlow<Boolean> = recordVideoUseCase.isRecording

    private val _recordingDurationMillis = MutableStateFlow(0L)
    val recordingDurationMillis: StateFlow<Long> = _recordingDurationMillis.asStateFlow()

    private val _lastRecordedVideo = MutableStateFlow<MediaItem.Video?>(null)
    val lastRecordedVideo: StateFlow<MediaItem.Video?> = _lastRecordedVideo.asStateFlow()

    // Durable until dismissed, so a failure isn't lost if nobody was watching (design doc 01 §4.4).
    private val _recordingError = MutableStateFlow<String?>(null)
    val recordingError: StateFlow<String?> = _recordingError.asStateFlow()

    private var tickerJob: Job? = null
    private var starting = false

    init {
        viewModelScope.launch {
            isRecording.collect { recording -> if (recording) startTicker() else stopTicker() }
        }
        viewModelScope.launch {
            recordVideoUseCase.results.filterNotNull().collect { event ->
                when (val result = event.result) {
                    is RecordingResult.Saved -> {
                        Log.i(TAG, "recording saved to ${result.uri}")
                        _lastRecordedVideo.value = galleryRepository.readVideo(result.uri)
                    }
                    is RecordingResult.Discarded -> Log.w(TAG, "recording discarded: ${result.reason}")
                    is RecordingResult.Failed -> {
                        Log.e(TAG, "recording failed", result.error)
                        _recordingError.value = "Video couldn't be saved"
                    }
                }
            }
        }
    }

    fun startRecording() {
        if (isRecording.value || starting) return
        Log.d(TAG, "startRecording: requested")
        starting = true
        viewModelScope.launch {
            recordVideoUseCase.start()
                .onSuccess { Log.i(TAG, "startRecording: started") }
                .onFailure { error ->
                    Log.e(TAG, "startRecording: failed", error)
                    _recordingError.value = "Couldn't start recording"
                }
            starting = false
        }
    }

    fun stopRecording() {
        if (!isRecording.value) return
        Log.d(TAG, "stopRecording: requested")
        viewModelScope.launch {
            // The saved clip arrives through recordVideoUseCase.results.
            recordVideoUseCase.stop().onFailure { error ->
                Log.e(TAG, "stopRecording: failed", error)
                _recordingError.value = "Video couldn't be saved"
            }
        }
    }

    fun dismissRecordingError() {
        _recordingError.value = null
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
        _recordingDurationMillis.value = 0L
    }
}
