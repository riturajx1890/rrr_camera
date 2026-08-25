package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

private val GRID_LINE_COLOR = Color.White.copy(alpha = 0.4f)
private const val GRID_LINE_WIDTH_PX = 1.5f

/** Rule-of-thirds overlay. Always on for now — a real toggle lands with GridSetting in Step 33. */
@Composable
fun GridOverlay(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val thirdWidth = size.width / 3f
        val thirdHeight = size.height / 3f

        for (i in 1..2) {
            drawLine(
                color = GRID_LINE_COLOR,
                start = androidx.compose.ui.geometry.Offset(thirdWidth * i, 0f),
                end = androidx.compose.ui.geometry.Offset(thirdWidth * i, size.height),
                strokeWidth = GRID_LINE_WIDTH_PX
            )
            drawLine(
                color = GRID_LINE_COLOR,
                start = androidx.compose.ui.geometry.Offset(0f, thirdHeight * i),
                end = androidx.compose.ui.geometry.Offset(size.width, thirdHeight * i),
                strokeWidth = GRID_LINE_WIDTH_PX
            )
        }
    }
}
