package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraSize

private val GRID_LINE_COLOR = Color.White.copy(alpha = CameraAlpha.faint)

/** Rule-of-thirds overlay, shown when the grid setting is on. Hairline width, so it guides without competing with the scene. */
@Composable
fun GridOverlay(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val lineWidth = CameraSize.hairline.toPx()
        val thirdWidth = size.width / 3f
        val thirdHeight = size.height / 3f

        for (i in 1..2) {
            drawLine(
                color = GRID_LINE_COLOR,
                start = androidx.compose.ui.geometry.Offset(thirdWidth * i, 0f),
                end = androidx.compose.ui.geometry.Offset(thirdWidth * i, size.height),
                strokeWidth = lineWidth
            )
            drawLine(
                color = GRID_LINE_COLOR,
                start = androidx.compose.ui.geometry.Offset(0f, thirdHeight * i),
                end = androidx.compose.ui.geometry.Offset(size.width, thirdHeight * i),
                strokeWidth = lineWidth
            )
        }
    }
}
