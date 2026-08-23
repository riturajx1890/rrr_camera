package com.rrrcamera.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val RRRCameraColorScheme = darkColorScheme(
    primary = CameraAccent,
    onPrimary = CameraBackground,
    background = CameraBackground,
    onBackground = CameraOnSurface,
    surface = CameraSurface,
    onSurface = CameraOnSurface,
    surfaceVariant = CameraSurfaceVariant,
    onSurfaceVariant = CameraOnSurfaceMuted,
    error = CameraRecordRed,
)

@Composable
fun RRRCameraTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = RRRCameraColorScheme,
        typography = RRRCameraTypography,
        content = content
    )
}
