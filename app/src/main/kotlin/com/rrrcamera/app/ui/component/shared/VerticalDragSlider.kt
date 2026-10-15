package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

private val SLIDER_HEIGHT = 250.dp
private val SLIDER_WIDTH = 30.dp
private val TRACK_MARGIN = 28.dp
private val TRACK_LENGTH = SLIDER_HEIGHT - TRACK_MARGIN * 2

/**
 * Shared vertical drag track behind VerticalExposureSlider and
 * ManualFocusSlider: dark pill, thin track, [accentColor] fill from the
 * bottom up to [progress] (0..1), and a label slot at each end. It owns only
 * the drawing and the gesture — [onDrag] receives each drag movement as a
 * fraction of the track length (positive = upward), and the caller decides
 * what that means (whole exposure steps, continuous focus distance).
 */
@Composable
fun VerticalDragSlider(
    progress: Float,
    accentColor: Color,
    onDrag: (trackFraction: Float) -> Unit,
    modifier: Modifier = Modifier,
    onDragStart: () -> Unit = {},
    topLabel: @Composable BoxScope.() -> Unit = {},
    bottomLabel: @Composable BoxScope.() -> Unit = {}
) {
    val latestOnDrag by rememberUpdatedState(onDrag)
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val trackLengthPx = with(LocalDensity.current) { TRACK_LENGTH.toPx() }

    Box(
        modifier = modifier
            .height(SLIDER_HEIGHT)
            .width(SLIDER_WIDTH)
            .clip(RoundedCornerShape(15.dp))
            .background(Color.Black.copy(alpha = 0.5f))
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { latestOnDragStart() },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        latestOnDrag(-dragAmount / trackLengthPx)
                    }
                )
            }
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .width(2.dp)
                .height(TRACK_LENGTH)
                .background(Color.White.copy(alpha = 0.3f))
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = TRACK_MARGIN)
                .width(2.dp)
                .height(TRACK_LENGTH * progress.coerceIn(0f, 1f))
                .background(accentColor)
        )
        topLabel()
        bottomLabel()
    }
}
