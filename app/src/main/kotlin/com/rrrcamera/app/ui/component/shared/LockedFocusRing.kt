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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrrcamera.app.ui.theme.CameraAccent
import kotlin.math.roundToInt

private val RING_SIZE = 72.dp
private val CORNER_LENGTH = 16.dp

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
        Canvas(modifier = Modifier.size(RING_SIZE)) {
            val corner = CORNER_LENGTH.toPx()
            val strokeWidth = 2.dp.toPx()
            val w = size.width
            val h = size.height
            drawLine(CameraAccent, Offset(0f, corner), Offset(0f, 0f), strokeWidth)
            drawLine(CameraAccent, Offset(0f, 0f), Offset(corner, 0f), strokeWidth)
            drawLine(CameraAccent, Offset(w - corner, 0f), Offset(w, 0f), strokeWidth)
            drawLine(CameraAccent, Offset(w, 0f), Offset(w, corner), strokeWidth)
            drawLine(CameraAccent, Offset(0f, h - corner), Offset(0f, h), strokeWidth)
            drawLine(CameraAccent, Offset(0f, h), Offset(corner, h), strokeWidth)
            drawLine(CameraAccent, Offset(w - corner, h), Offset(w, h), strokeWidth)
            drawLine(CameraAccent, Offset(w, h), Offset(w, h - corner), strokeWidth)
        }
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.38f))
                .padding(4.dp)
        ) {
            Icon(imageVector = Icons.Filled.Lock, contentDescription = null, tint = CameraAccent, modifier = Modifier.size(16.dp))
        }
    }
}

/** The floating "AE/AF LOCK" pill shown near the top of the viewfinder while locked. */
@Composable
fun AeAfLockBadge(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(CameraAccent.copy(alpha = 0.85f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = Icons.Filled.Lock, contentDescription = null, tint = Color.Black, modifier = Modifier.size(14.dp))
        Text(
            text = "  AE/AF LOCK",
            color = Color.Black,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
