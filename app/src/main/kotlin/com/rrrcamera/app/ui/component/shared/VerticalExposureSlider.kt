package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrrcamera.app.ui.theme.CameraAccent
import kotlin.math.roundToInt

private val SLIDER_HEIGHT = 250.dp
private val SLIDER_WIDTH = 30.dp
private val TRACK_MARGIN = 28.dp

/**
 * Vertical drag exposure control — replaces the old always-visible
 * horizontal slider with a collapsible viewfinder overlay (sun-icon toggle
 * + this), matching the reference app's layout. Drag up = brighter,
 * matching a real camera's exposure dial convention.
 */
@Composable
fun VerticalExposureSlider(
    value: Int,
    min: Int,
    max: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    labelMin: String = "$min",
    labelMax: String = "+$max"
) {
    if (min >= max) return
    val haptic = LocalHapticFeedback.current
    val latestValue by rememberUpdatedState(value)
    var dragAccumulatorPx by remember { mutableFloatStateOf(0f) }

    val trackHeightPx = with(LocalDensity.current) { (SLIDER_HEIGHT - TRACK_MARGIN * 2).toPx() }
    val progress = ((value - min).toFloat() / (max - min)).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .height(SLIDER_HEIGHT)
            .width(SLIDER_WIDTH)
            .clip(RoundedCornerShape(15.dp))
            .background(Color.Black.copy(alpha = 0.5f))
            .pointerInput(min, max) {
                detectVerticalDragGestures(
                    onDragStart = { dragAccumulatorPx = 0f },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        dragAccumulatorPx += dragAmount
                        val deltaSteps = -(dragAccumulatorPx / (trackHeightPx / (max - min))).roundToInt()
                        val newValue = (latestValue + deltaSteps).coerceIn(min, max)
                        if (newValue != latestValue) {
                            dragAccumulatorPx = 0f
                            onValueChange(newValue)
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                )
            }
    ) {
        // Track background
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .width(2.dp)
                .height(SLIDER_HEIGHT - TRACK_MARGIN * 2)
                .background(Color.White.copy(alpha = 0.3f))
        )
        // Track active (from bottom up to current progress)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = TRACK_MARGIN)
                .width(2.dp)
                .height((SLIDER_HEIGHT - TRACK_MARGIN * 2) * progress)
                .background(CameraAccent)
        )
        Text(text = labelMax, color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
        Text(text = labelMin, color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
    }
}
