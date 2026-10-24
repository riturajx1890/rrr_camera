package com.rrrcamera.app.data.repository

import com.rrrcamera.app.data.model.AppSettings
import com.rrrcamera.app.data.model.HdrMode
import com.rrrcamera.app.data.model.VideoQuality
import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    val settings: Flow<AppSettings>

    suspend fun setJpegQuality(value: Int)
    suspend fun setStabilizationEnabled(enabled: Boolean)
    suspend fun setVideoQuality(quality: VideoQuality)
    suspend fun setVideoFps(fps: Int)
    suspend fun setHdrMode(mode: HdrMode)
    suspend fun setRawEnabled(enabled: Boolean)
    suspend fun setTimerSeconds(seconds: Int)
    suspend fun setGridEnabled(enabled: Boolean)
    suspend fun setSaveLocation(enabled: Boolean)
}
