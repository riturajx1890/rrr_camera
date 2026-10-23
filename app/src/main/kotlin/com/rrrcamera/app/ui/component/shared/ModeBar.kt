package com.rrrcamera.app.ui.component.shared

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rrrcamera.app.core.constants.AppStrings
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraMotion
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraSize
import com.rrrcamera.app.ui.theme.CameraText

// Portrait · Night · Photo · Video, centered on Photo — matches the reference
// app's mode bar. The order comes from SWIPEABLE_MODES so the bar and the
// preview swipe can't disagree; this only pairs each mode with its label. Pro
// isn't shown here (it has no dedicated UI yet); the CaptureMode enum itself
// is untouched.
private val MODE_LABELS = mapOf(
    CaptureMode.PORTRAIT to AppStrings.MODE_PORTRAIT,
    CaptureMode.NIGHT to AppStrings.MODE_NIGHT,
    CaptureMode.PHOTO to AppStrings.MODE_PHOTO,
    CaptureMode.VIDEO to AppStrings.MODE_VIDEO
)
private val MODES = SWIPEABLE_MODES.map { it to MODE_LABELS.getValue(it) }
private val ITEM_WIDTH = CameraSize.modeItemWidth

/** Photo, Video, Portrait, and Night are all wired to real capture pipelines now — Pro is still an inert label. */
@Composable
fun ModeBar(
    selectedMode: CaptureMode,
    onModeSelected: (CaptureMode) -> Unit,
    modifier: Modifier = Modifier,
    /** True while a capture or recording is in progress: switching mode then would tear the session down mid-shot. */
    isLocked: Boolean = false
) {
    val listState = rememberLazyListState()
    val selectedIndex = MODES.indexOfFirst { it.first == selectedMode }.coerceAtLeast(0)
    var isFirst by remember { mutableStateOf(true) }

    BoxWithConstraints(modifier = modifier.height(CameraSize.modeBarHeight)) {
        val sidePadding = (maxWidth / 2 - ITEM_WIDTH / 2).coerceAtLeast(0.dp)

        LaunchedEffect(selectedIndex) {
            if (isFirst) {
                isFirst = false
                listState.scrollToItem(selectedIndex)
            } else {
                listState.animateScrollToItem(selectedIndex)
            }
        }

        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = sidePadding)
        ) {
            items(MODES.size) { index ->
                val (mode, label) = MODES[index]
                val isEnabled = mode != CaptureMode.PRO && !isLocked
                val isSelected = mode == selectedMode
                val textColor by animateColorAsState(
                    targetValue = when {
                        !isEnabled -> CameraOnSurface.copy(alpha = CameraAlpha.disabled)
                        isSelected -> CameraAccent
                        else -> CameraOnSurface.copy(alpha = CameraAlpha.muted)
                    },
                    animationSpec = tween(CameraMotion.MODE_SWAP_MS),
                    label = "modeColor"
                )

                Column(
                    modifier = Modifier
                        .width(ITEM_WIDTH)
                        .clickable(enabled = isEnabled) { onModeSelected(mode) },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = label,
                        color = textColor,
                        style = if (isSelected) CameraText.mode.copy(fontWeight = FontWeight.SemiBold) else CameraText.mode
                    )
                }
            }
        }
    }
}
