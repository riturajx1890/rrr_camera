package com.rrrcamera.app.ui.component.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraRadius
import com.rrrcamera.app.ui.theme.CameraSpacing
import com.rrrcamera.app.ui.theme.CameraText

/**
 * Confirms which filter is active while framing the shot — the filter strip
 * itself may be scrolled out of view or not visible. Hidden for Main/null
 * since there's nothing worth reporting when nothing's actually applied.
 */
@Composable
fun PhotoModeIndicator(
    filterName: String?,
    modifier: Modifier = Modifier
) {
    if (filterName == null || filterName == "Main") return
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(CameraRadius.md))
            .background(Color.Black.copy(alpha = CameraAlpha.scrim))
            .padding(horizontal = CameraSpacing.sm, vertical = CameraSpacing.xs)
    ) {
        Text(text = filterName, color = CameraOnSurface, style = CameraText.badge)
    }
}
