package com.rrrcamera.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrrcamera.app.data.model.AppSettings
import com.rrrcamera.app.data.model.HdrMode
import com.rrrcamera.app.data.model.VideoQuality
import com.rrrcamera.app.data.repository.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val settingsRepository: SettingsRepository) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    fun setJpegQuality(value: Int) {
        viewModelScope.launch { settingsRepository.setJpegQuality(value) }
    }

    fun setStabilizationEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setStabilizationEnabled(enabled) }
    }

    fun setVideoQuality(quality: VideoQuality) {
        viewModelScope.launch { settingsRepository.setVideoQuality(quality) }
    }

    fun setVideoFps(fps: Int) {
        viewModelScope.launch { settingsRepository.setVideoFps(fps) }
    }

    fun setHdrMode(mode: HdrMode) {
        viewModelScope.launch { settingsRepository.setHdrMode(mode) }
    }

    fun setRawEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setRawEnabled(enabled) }
    }

    fun setTimerSeconds(seconds: Int) {
        viewModelScope.launch { settingsRepository.setTimerSeconds(seconds) }
    }

    fun setGridEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setGridEnabled(enabled) }
    }

    fun setSaveLocation(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setSaveLocation(enabled) }
    }
}
