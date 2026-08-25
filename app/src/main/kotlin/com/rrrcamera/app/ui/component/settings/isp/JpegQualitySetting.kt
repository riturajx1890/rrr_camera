package com.rrrcamera.app.ui.component.settings.isp

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rrrcamera.app.ui.component.settings.shared.SettingsOptionRow

private val QUALITY_OPTIONS = listOf(90, 95, 97, 100)

/** Feeds ImageCapture.Builder's JPEG quality (via IspTuning.applyToImageCapture) AND the re-compress path any filtered/HDR/Night/Portrait photo goes through (see GalleryRepositoryImpl.overwritePhoto) — both call sites read this from CameraConfig.jpegQuality. */
@Composable
fun JpegQualitySetting(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    SettingsOptionRow(
        title = "JPEG quality",
        options = QUALITY_OPTIONS.map { it to it.toString() },
        selected = selected,
        onSelect = onSelect,
        modifier = modifier
    )
}
