package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrrcamera.app.profiles.BaseFilter
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraOnSurfaceMuted
import com.rrrcamera.app.ui.theme.CameraSurfaceVariant

/**
 * No live-camera-filtered thumbnail (that needs the live-preview GL pipeline
 * this project deliberately isn't building) — just a labeled swatch that
 * shows selection state and premium locking. Real thumbnail imagery can
 * replace this later without changing any caller.
 */
@Composable
fun FilterThumbnail(
    filter: BaseFilter,
    isSelected: Boolean,
    isLocked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(if (isLocked) CameraSurfaceVariant.copy(alpha = 0.5f) else CameraSurfaceVariant)
                .border(
                    width = if (isSelected) 2.dp else 0.dp,
                    color = CameraAccent,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (isLocked) {
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = "Locked — premium",
                    tint = CameraOnSurfaceMuted
                )
            } else {
                Text(
                    text = filter.name.take(2).uppercase(),
                    color = CameraOnSurface,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = filter.name,
            color = when {
                isLocked -> CameraOnSurfaceMuted.copy(alpha = 0.6f)
                isSelected -> CameraAccent
                else -> CameraOnSurfaceMuted
            },
            fontSize = 11.sp
        )
    }
}
