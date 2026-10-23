package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.semantics.Role
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraBackground
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraRadius
import com.rrrcamera.app.ui.theme.CameraSize
import com.rrrcamera.app.ui.theme.CameraSpacing
import com.rrrcamera.app.ui.theme.CameraText
import kotlin.math.abs

private const val PIXELS_PER_STEP = 20f
private const val SNAP_THRESHOLD = 0.15f

/**
 * Zoom pill, modelled on the vivo camera's `ZoomCircleGroup`: a translucent
 * rounded bar holding one circular button per real physical-lens tick (see
 * LensDetector). Dragging anywhere on the bar changes zoom continuously, with
 * a magnetic snap toward each tick. The lens currently in use is a filled gold
 * circle showing the live zoom value; the others are dimmed circles showing
 * their own fixed ratio, and tapping one snaps straight to that lens.
 *
 * Same drag/snap/haptic behaviour as before — only the look changed from a
 * text row with dotted separators to vivo's circle group.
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
    val buttonZooms = buildZoomPresets(ticks, minZoom, maxZoom)
    if (buttonZooms.size < 2) return
    val haptic = LocalHapticFeedback.current
    val latestRatio by rememberUpdatedState(currentRatio)
    var dragZoom by remember { mutableFloatStateOf(currentRatio) }

    val activeBase = buttonZooms.lastOrNull { currentRatio >= it - 0.01f } ?: buttonZooms.first()

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(CameraRadius.pill))
            .background(Color.Black.copy(alpha = CameraAlpha.scrim))
            .padding(horizontal = CameraSpacing.xs, vertical = CameraSpacing.xxs)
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
        horizontalArrangement = Arrangement.spacedBy(CameraSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        buttonZooms.forEach { z ->
            val isActive = z == activeBase
            val displayValue = if (isActive) currentRatio else z
            ZoomPresetButton(
                label = formatZoom(displayValue),
                active = isActive,
                onClick = { onZoomChanged(z) }
            )
        }
    }
}

/**
 * One lens-preset circle. Active (the lens in use) is a filled accent disc
 * with dark text showing the live ratio; inactive is a dimmed circle showing
 * its own fixed ratio.
 */
@Composable
private fun ZoomPresetButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(CameraSize.zoomButton)
            .clip(CircleShape)
            .background(if (active) CameraAccent else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (active) CameraBackground else CameraOnSurface.copy(alpha = CameraAlpha.muted),
            style = CameraText.label
        )
    }
}

/**
 * The preset buttons the zoom pill shows, derived from the physical lenses the
 * device actually has. [ticks] are the real per-lens ratios (e.g. 0.6 / 1 / 3),
 * which is `config.availableZoomRatios`:
 *
 *  - an **ultra-wide** (any lens below 1x) adds its own ratio, e.g. 0.6x;
 *  - the **main** lens always gives 1x, plus a 2x digital-crop preset;
 *  - a **telephoto** (any lens above 1x) adds its ratio *and twice it*, e.g. a
 *    3x tele adds 3x and 6x.
 *
 * So UW + main + 3x tele → `0.6x · 1x · 2x · 3x · 6x`; a main-only phone →
 * `1x · 2x`. Everything is clamped to [minZoom]..[maxZoom] (a 6x preset is
 * dropped on a phone that only reaches 4x) and de-duplicated within a small
 * epsilon, so a tele that happens to sit at ~2x never prints 2x twice.
 */
internal fun buildZoomPresets(ticks: List<Float>, minZoom: Float, maxZoom: Float): List<Float> {
    val result = mutableListOf<Float>()
    fun add(value: Float) {
        if (value < minZoom - 0.01f || value > maxZoom + 0.01f) return
        if (result.none { abs(it - value) < 0.05f }) result += value
    }
    // Ultra-wide lenses (below 1x) show their own ratio.
    ticks.filter { it < 0.95f }.sorted().forEach { add(it) }
    // Main lens.
    add(1f)
    // Telephoto lenses (above 1x): the lens ratio and twice it (a common long preset).
    ticks.filter { it > 1.9f }.sorted().forEach { tele ->
        add(tele)
        add(tele * 2f)
    }
    // A 2x digital-crop preset on the main lens — unless a real lens already sits near 2x.
    if (result.none { abs(it - 2f) < 0.3f }) add(2f)
    return result.sorted()
}

private fun formatZoom(value: Float): String =
    if (value == value.toInt().toFloat()) "${value.toInt()}x" else "%.1fx".format(value)
