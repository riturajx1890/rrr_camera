package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.rrrcamera.app.data.model.CaptureMode
import kotlin.math.abs

/**
 * The capture modes the user can swipe between on the preview, in the same
 * left-to-right order the [ModeBar] shows them. This is the single source of
 * that order — the mode bar builds its row from this list too, so the bar and
 * the swipe can never disagree about which mode is "next".
 *
 * Pro is deliberately absent: it has no capture pipeline or dedicated UI yet,
 * so neither the bar nor a swipe should land on it (matches ModeBar, which
 * only ever shows it as an inert label).
 */
val SWIPEABLE_MODES: List<CaptureMode> = listOf(
    CaptureMode.PORTRAIT,
    CaptureMode.NIGHT,
    CaptureMode.PHOTO,
    CaptureMode.VIDEO
)

/**
 * The mode a horizontal swipe lands on, or null when there's nowhere to go
 * (already at the first mode and swiping right, or the last and swiping left,
 * or [current] isn't a swipeable mode). [swipeLeft] is true when the finger
 * moved left — which, like every stock camera, advances to the *next* mode on
 * the right, just as dragging a carousel leftwards brings the next item in.
 */
fun modeAfterSwipe(current: CaptureMode, swipeLeft: Boolean): CaptureMode? {
    val index = SWIPEABLE_MODES.indexOf(current)
    if (index < 0) return null
    val target = if (swipeLeft) index + 1 else index - 1
    return SWIPEABLE_MODES.getOrNull(target)
}

// A swipe shorter than this is treated as a stray touch and ignored, so a
// tap-to-focus or a small finger wobble never changes the mode.
private val SWIPE_THRESHOLD = 56.dp

/**
 * Lets a horizontal swipe on the preview change the capture mode, the way
 * stock camera apps do. A no-op when [enabled] is false (a capture or
 * recording is in progress — switching then would tear the session down).
 * Pairs with [ModeBar], which stays the primary, discoverable control; this
 * is the gesture shortcut over the live preview.
 *
 * The gesture only reacts to a drag, so the child [Viewfinder]'s tap- and
 * long-press-to-focus still work untouched.
 */
fun Modifier.modeSwipe(
    enabled: Boolean,
    currentMode: CaptureMode,
    onModeSelected: (CaptureMode) -> Unit
): Modifier = if (!enabled) this else pointerInput(currentMode) {
    val thresholdPx = SWIPE_THRESHOLD.toPx()
    var totalDrag = 0f
    detectHorizontalDragGestures(
        onDragStart = { totalDrag = 0f },
        onDragEnd = {
            if (abs(totalDrag) >= thresholdPx) {
                modeAfterSwipe(currentMode, swipeLeft = totalDrag < 0f)?.let(onModeSelected)
            }
        },
        onHorizontalDrag = { change, dragAmount ->
            change.consume()
            totalDrag += dragAmount
        }
    )
}
