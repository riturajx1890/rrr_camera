package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraBackground
import com.rrrcamera.app.ui.theme.CameraOnSurface
import kotlin.math.abs

private const val PIXELS_PER_STEP = 20f
private const val SNAP_THRESHOLD = 0.15f

/**
 * Horizontal drag-to-zoom pill row — ported from the reference app's
 * ZoomControl: dragging anywhere on the bar changes zoom continuously, with
 * a magnetic snap toward each real physical-lens tick (see LensDetector);
 * the currently-active tick shows the live zoom value as a filled gold pill
 * instead of the physical lens's own fixed ratio, tapping the pill snaps
 * back to that lens's exact ratio.
 */
@Composable
fun ZoomBar(
    currentRatio: Float,
    ticks: List<Float>,
    minZoom: Float,
    maxZoom: Float,
    onZoomChanged: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    if (ticks.size < 2) return
    val haptic = LocalHapticFeedback.current
    val latestRatio by rememberUpdatedState(currentRatio)
    var dragZoom by remember { mutableFloatStateOf(currentRatio) }

    val buttonZooms = remember(ticks, minZoom, maxZoom) { buildButtonZooms(ticks, minZoom, maxZoom) }
    val activeBase = buttonZooms.lastOrNull { currentRatio >= it - 0.01f } ?: buttonZooms.first()

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(Color.Black.copy(alpha = 0.5f))
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .pointerInput(minZoom, maxZoom, buttonZooms) {
                detectHorizontalDragGestures(
                    onDragStart = { dragZoom = latestRatio },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val deltaZoom = -(dragAmount / PIXELS_PER_STEP) * 0.1f
                        dragZoom = (dragZoom + deltaZoom).coerceIn(minZoom, maxZoom)

                        var snapped = dragZoom
                        for (z in buttonZooms) {
                            if (abs(dragZoom - z) < SNAP_THRESHOLD) {
                                snapped = z
                                break
                            }
                        }
                        if (abs(snapped - latestRatio) > 0.01f) {
                            if (buttonZooms.any { abs(it - snapped) < 0.001f } && buttonZooms.none { abs(it - latestRatio) < 0.001f }) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onZoomChanged(snapped)
                        }
                    }
                )
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        buttonZooms.forEachIndexed { index, z ->
            val isBase = z == activeBase
            val isExact = abs(z - currentRatio) < 0.05f
            val displayValue = if (isBase) currentRatio else z

            if (isBase && !isExact) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(CameraAccent)
                        .clickable { onZoomChanged(z) }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(text = formatZoom(displayValue), color = CameraBackground, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Text(
                    text = formatZoom(displayValue),
                    color = if (isExact) CameraAccent else CameraOnSurface,
                    fontWeight = if (isExact) FontWeight.Bold else FontWeight.SemiBold,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clickable { onZoomChanged(z) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            if (index < buttonZooms.lastIndex) {
                Text(text = " · · · ", color = CameraOnSurface.copy(alpha = 0.4f), fontSize = 10.sp)
            }
        }
    }
}

/** Real physical-lens ticks plus 1.0x (if in range) — the extra synthetic 2x/digital-zoom markers this used to add cluttered the bar with steps that aren't distinct lenses; continuous drag between the remaining ticks already covers every ratio in between. The one synthetic tick kept is a 2x digital-zoom preset (pure in-sensor crop on the main lens, no lens switch involved) for devices with no real telephoto beyond 1x, so those users aren't left with only a 1x button. */
private fun buildButtonZooms(ticks: List<Float>, minZoom: Float, maxZoom: Float): List<Float> {
    val zooms = ticks.toMutableSet()
    if (zooms.none { abs(it - 1f) < 0.01f } && minZoom <= 1f && maxZoom >= 1f) zooms += 1f
    if (zooms.none { it > 1.5f } && maxZoom >= 2f) zooms += 2f
    return zooms.sorted()
}

private fun formatZoom(value: Float): String =
    if (value == value.toInt().toFloat()) "${value.toInt()}x" else "%.1fx".format(value)
