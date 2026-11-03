package com.rrrcamera.app.data.repository

import com.rrrcamera.app.data.model.AppSettings
import com.rrrcamera.app.data.model.HdrMode
import com.rrrcamera.app.data.model.VideoQuality
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Settings held in memory, for tests that build a real CameraRepositoryImpl. */
internal class FakeSettings : SettingsRepository {
    val state = MutableStateFlow(AppSettings())
    override val settings = state
    override suspend fun setJpegQuality(value: Int) = state.update { it.copy(jpegQuality = value) }
    override suspend fun setStabilizationEnabled(enabled: Boolean) = state.update { it.copy(stabilizationEnabled = enabled) }
    override suspend fun setVideoQuality(quality: VideoQuality) = state.update { it.copy(videoQuality = quality) }
    override suspend fun setVideoFps(fps: Int) = state.update { it.copy(videoFps = fps) }
    override suspend fun setHdrMode(mode: HdrMode) = state.update { it.copy(hdrMode = mode) }
    override suspend fun setRawEnabled(enabled: Boolean) = state.update { it.copy(rawEnabled = enabled) }
    override suspend fun setTimerSeconds(seconds: Int) = state.update { it.copy(timerSeconds = seconds) }
    override suspend fun setGridEnabled(enabled: Boolean) = state.update { it.copy(gridEnabled = enabled) }
    override suspend fun setSaveLocation(enabled: Boolean) = state.update { it.copy(saveLocation = enabled) }
}

/** A gallery that fails the test if anything touches it. */
internal fun unusedGallery(): GalleryRepository =
    Proxy.newProxyInstance(GalleryRepository::class.java.classLoader, arrayOf(GalleryRepository::class.java)) { _, method, _ ->
        error("gallery not used in these tests: ${method.name}")
    } as GalleryRepository
