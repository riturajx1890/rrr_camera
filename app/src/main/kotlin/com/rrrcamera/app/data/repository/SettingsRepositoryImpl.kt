package com.rrrcamera.app.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.rrrcamera.app.core.tuning.IspTuningConstants
import com.rrrcamera.app.data.model.AppSettings
import com.rrrcamera.app.data.model.HdrMode
import com.rrrcamera.app.data.model.VideoQuality
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "rrr_settings")

private object Keys {
    val JPEG_QUALITY = intPreferencesKey("jpeg_quality")
    val STABILIZATION_ENABLED = booleanPreferencesKey("stabilization_enabled")
    val VIDEO_QUALITY = stringPreferencesKey("video_quality")
    val VIDEO_FPS = intPreferencesKey("video_fps")
    val HDR_MODE = stringPreferencesKey("hdr_mode")
    val RAW_ENABLED = booleanPreferencesKey("raw_enabled")
    val TIMER_SECONDS = intPreferencesKey("timer_seconds")
    val GRID_ENABLED = booleanPreferencesKey("grid_enabled")
    val SAVE_LOCATION = booleanPreferencesKey("save_location")
}

/**
 * Preferences DataStore, not proto/Typed DataStore — every setting here is a
 * flat scalar (Int/Boolean/an enum stored as its name), no nested schema
 * worth a .proto file for. Enum values are stored as plain strings and
 * decoded defensively (fall back to the default rather than crash) so a
 * future renamed/removed enum constant can't corrupt an existing install's
 * saved preferences into an unreadable state.
 */
class SettingsRepositoryImpl(private val context: Context) : SettingsRepository {

    override val settings: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            jpegQuality = prefs[Keys.JPEG_QUALITY] ?: IspTuningConstants.JPEG_QUALITY,
            stabilizationEnabled = prefs[Keys.STABILIZATION_ENABLED] ?: IspTuningConstants.VIDEO_STABILIZATION_ENABLED,
            videoQuality = prefs[Keys.VIDEO_QUALITY]?.let { name -> runCatching { VideoQuality.valueOf(name) }.getOrNull() }
                ?: VideoQuality.FHD,
            videoFps = prefs[Keys.VIDEO_FPS] ?: IspTuningConstants.AE_TARGET_FPS,
            hdrMode = prefs[Keys.HDR_MODE]?.let { name -> runCatching { HdrMode.valueOf(name) }.getOrNull() } ?: HdrMode.OFF,
            rawEnabled = prefs[Keys.RAW_ENABLED] ?: false,
            timerSeconds = prefs[Keys.TIMER_SECONDS] ?: 0,
            gridEnabled = prefs[Keys.GRID_ENABLED] ?: false,
            saveLocation = prefs[Keys.SAVE_LOCATION] ?: false
        )
    }

    override suspend fun setJpegQuality(value: Int) {
        context.settingsDataStore.edit { it[Keys.JPEG_QUALITY] = value }
    }

    override suspend fun setStabilizationEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.STABILIZATION_ENABLED] = enabled }
    }

    override suspend fun setVideoQuality(quality: VideoQuality) {
        context.settingsDataStore.edit { it[Keys.VIDEO_QUALITY] = quality.name }
    }

    override suspend fun setVideoFps(fps: Int) {
        context.settingsDataStore.edit { it[Keys.VIDEO_FPS] = fps }
    }

    override suspend fun setHdrMode(mode: HdrMode) {
        context.settingsDataStore.edit { it[Keys.HDR_MODE] = mode.name }
    }

    override suspend fun setRawEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.RAW_ENABLED] = enabled }
    }

    override suspend fun setTimerSeconds(seconds: Int) {
        context.settingsDataStore.edit { it[Keys.TIMER_SECONDS] = seconds }
    }

    override suspend fun setGridEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.GRID_ENABLED] = enabled }
    }

    override suspend fun setSaveLocation(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.SAVE_LOCATION] = enabled }
    }
}
