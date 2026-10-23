package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraRadius
import com.rrrcamera.app.ui.theme.CameraSize
import com.rrrcamera.app.ui.theme.CameraSpacing
import com.rrrcamera.app.ui.theme.CameraText
import kotlin.math.roundToInt

private val RING_SIZE = CameraSize.focusRing

/** Persistent (no auto-revert) bracket-corner ring shown while AE/AF is long-press-locked — same bracket style as the plain tap FocusRing, plus a small lock badge and a top "AE/AF LOCK" pill. Tapping the ring unlocks. */
@Composable
fun LockedFocusRing(
    centerPx: Offset,
    onTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(RING_SIZE)
            .offset {
                val ringPx = RING_SIZE.toPx()
                IntOffset((centerPx.x - ringPx / 2).roundToInt(), (centerPx.y - ringPx / 2).roundToInt())
            }
            .clickable(onClick = onTap)
    ) {
        Canvas(modifier = Modifier.size(RING_SIZE)) { drawFocusBrackets() }
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = CameraAlpha.scrim))
                .padding(CameraSpacing.xs)
        ) {
            Icon(imageVector = Icons.Filled.Lock, contentDescription = null, tint = CameraAccent, modifier = Modifier.size(CameraSpacing.lg))
        }
    }
}

/** The floating "AE/AF LOCK" pill shown near the top of the viewfinder while locked. */
@Composable
fun AeAfLockBadge(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(CameraRadius.sm))
            .background(CameraAccent)
            .padding(horizontal = CameraSpacing.md, vertical = CameraSpacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = Icons.Filled.Lock, contentDescription = null, tint = Color.Black, modifier = Modifier.size(CameraSpacing.md))
        Text(
            text = "  AE/AF LOCK",
            color = Color.Black,
            style = CameraText.badge.copy(fontWeight = FontWeight.Bold)
        )
    }
}
