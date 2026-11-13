package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraAccentDim
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraRadius
import com.rrrcamera.app.ui.theme.CameraShutterWhite
import com.rrrcamera.app.ui.theme.CameraSize
import com.rrrcamera.app.ui.theme.CameraSpacing

/**
 * Colour of a camera control: accent when active, white normally, faded when
 * disabled — the one rule every icon and label on the camera screen follows.
 */
fun cameraControlTint(active: Boolean = false, enabled: Boolean = true): Color = when {
    !enabled -> CameraOnSurface.copy(alpha = CameraAlpha.disabled)
    active -> CameraAccent
    else -> CameraOnSurface
}

/**
 * A soft dark halo behind a control, so white icons stay readable over a
 * bright preview (sky, white wall) — the effect stock camera apps get from
 * icon shadows, done with a radial gradient so it works on every API level.
 */
private val ReadabilityHalo = Brush.radialGradient(
    0f to Color.Black.copy(alpha = CameraAlpha.halo),
    1f to Color.Transparent
)

/** Container for one camera control: a [CameraSize.touchTarget] square with the readability halo. */
@Composable
fun CameraControlBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .size(CameraSize.touchTarget)
            .clip(CircleShape)
            .background(ReadabilityHalo)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content
    )
}

/** An icon control: [CameraSize.touchTarget] target, [iconSize] glyph, tint from [cameraControlTint]. */
@Composable
fun CameraIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    iconSize: Dp = CameraSize.icon
) {
    CameraControlBox(onClick = onClick, modifier = modifier, enabled = enabled) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = cameraControlTint(active, enabled),
            modifier = Modifier.size(iconSize)
        )
    }
}

/** Translucent pill for controls floating over the preview (zoom, badges, messages). */
@Composable
fun CameraPill(
    modifier: Modifier = Modifier,
    background: Color = Color.Black.copy(alpha = CameraAlpha.scrim),
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(CameraRadius.pill))
            .background(background)
            .padding(horizontal = CameraSpacing.md, vertical = CameraSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/**
 * Shutter for every still mode (Photo, Portrait, Night): accent ring, white
 * disc, dimmed while a capture is running. Replaces three identical copies.
 */
@Composable
fun StillShutter(
    onCapture: () -> Unit,
    isCapturing: Boolean,
    modifier: Modifier = Modifier,
    contentDescription: String = "Take photo"
) {
    Box(
        modifier = modifier
            .size(CameraSize.shutter)
            .clip(CircleShape)
            .border(width = CameraSize.shutterRing, color = if (isCapturing) CameraAccentDim else CameraAccent, shape = CircleShape)
            .clickable(enabled = !isCapturing, role = Role.Button, onClickLabel = contentDescription, onClick = onCapture)
            // Found by accessibility services and the capture benchmark (UiAutomator By.desc).
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(CameraSize.shutter - CameraSize.shutterInset)
                .clip(CircleShape)
                .background(if (isCapturing) CameraShutterWhite.copy(alpha = CameraAlpha.busy) else CameraShutterWhite)
        )
    }
}
