package com.rrrcamera.app.ui.component.shared

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrrcamera.app.core.constants.AppStrings
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraOnSurface

// Portrait · Night · Photo · Video, centered on Photo — matches the reference
// app's mode bar. Pro isn't shown here (it has no dedicated UI yet); the
// CaptureMode enum itself is untouched.
private val MODES = listOf(
    CaptureMode.PORTRAIT to AppStrings.MODE_PORTRAIT,
    CaptureMode.NIGHT to AppStrings.MODE_NIGHT,
    CaptureMode.PHOTO to AppStrings.MODE_PHOTO,
    CaptureMode.VIDEO to AppStrings.MODE_VIDEO
)
private val ITEM_WIDTH = 80.dp

/** Photo, Video, Portrait, and Night are all wired to real capture pipelines now — Pro is still an inert label. */
@Composable
fun ModeBar(
    selectedMode: CaptureMode,
    onModeSelected: (CaptureMode) -> Unit,
    modifier: Modifier = Modifier,
    isRecording: Boolean = false
) {
    val listState = rememberLazyListState()
    val selectedIndex = MODES.indexOfFirst { it.first == selectedMode }.coerceAtLeast(0)
    var isFirst by remember { mutableStateOf(true) }

    BoxWithConstraints(modifier = modifier.height(40.dp)) {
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
                val isEnabled = mode != CaptureMode.PRO && !isRecording
                val isSelected = mode == selectedMode
                val underlineWidth by animateDpAsState(
                    targetValue = if (isSelected) 18.dp else 0.dp,
                    animationSpec = tween(200),
                    label = "modeUnderline"
                )

                Column(
                    modifier = Modifier
                        .width(ITEM_WIDTH)
                        .clickable(enabled = isEnabled) { onModeSelected(mode) },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = label,
                        color = when {
                            !isEnabled -> CameraOnSurface.copy(alpha = 0.3f)
                            isSelected -> CameraAccent
                            else -> CameraOnSurface.copy(alpha = 0.6f)
                        },
                        fontSize = if (isSelected) 13.5.sp else 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        letterSpacing = 0.8.sp
                    )
                    Box(
                        modifier = Modifier
                            .padding(top = 3.dp)
                            .height(2.dp)
                            .width(underlineWidth)
                            .clip(RoundedCornerShape(1.dp))
                            .background(CameraAccent)
                    )
                }
            }
        }
    }
}
