package com.rrrcamera.app.ui.component.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraSurfaceVariant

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
            .clip(RoundedCornerShape(12.dp))
            .background(CameraSurfaceVariant.copy(alpha = 0.7f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(text = filterName, color = CameraOnSurface, fontSize = 11.sp)
    }
}
