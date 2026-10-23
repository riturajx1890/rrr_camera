package com.rrrcamera.app.ui.component.shared

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraSize
import com.rrrcamera.app.ui.theme.CameraSpacing
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val RING_SIZE = CameraSize.focusRing
private val CORNER_LENGTH = CameraSpacing.lg
private const val ANIMATION_MS = 500

/**
 * Gold bracket-corner tap-to-focus indicator — scales 1.5x -> 1x while
 * fading out over the tail of the animation, matching the reference camera
 * app's focus feedback. [centerPx] is the tap position in the parent's own
 * pixel space (as reported by Viewfinder's pointerInput); [onFinished]
 * fires once so the caller can drop this composable from composition.
 */
@Composable
fun FocusRing(
    centerPx: Offset,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scale = remember { Animatable(1.5f) }
    val alpha = remember { Animatable(1f) }

    LaunchedEffect(centerPx) {
        launch { scale.animateTo(1f, tween(ANIMATION_MS, easing = LinearOutSlowInEasing)) }
        launch {
            alpha.animateTo(1f, tween(ANIMATION_MS * 3 / 5))
            alpha.animateTo(0f, tween(ANIMATION_MS * 2 / 5))
        }
        delay(ANIMATION_MS.toLong())
        onFinished()
    }

    Canvas(
        modifier = modifier
            .size(RING_SIZE)
            .offset {
                val ringPx = RING_SIZE.toPx()
                IntOffset((centerPx.x - ringPx / 2).roundToInt(), (centerPx.y - ringPx / 2).roundToInt())
            }
            .scale(scale.value)
            .alpha(alpha.value)
    ) {
        drawFocusBrackets()
    }
}

/** The four accent corner brackets shared by the tap and locked focus rings. */
internal fun DrawScope.drawFocusBrackets() {
    val corner = CORNER_LENGTH.toPx()
    val strokeWidth = CameraSize.strokeBold.toPx()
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
