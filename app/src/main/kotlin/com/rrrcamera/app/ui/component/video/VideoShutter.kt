package com.rrrcamera.app.ui.component.video

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.rrrcamera.app.ui.theme.CameraRadius
import com.rrrcamera.app.ui.theme.CameraRecordRed
import com.rrrcamera.app.ui.theme.CameraShutterWhite
import com.rrrcamera.app.ui.theme.CameraSize
import com.rrrcamera.app.ui.theme.CameraSpacing

private val OUTER_DIAMETER = CameraSize.shutter
private val CIRCLE_INSET = CameraSize.shutterInset
private val SQUARE_INSET = CameraSpacing.xl
private val SQUARE_CORNER = CameraRadius.md

@Composable
fun VideoShutter(
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    isRecording: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(OUTER_DIAMETER)
            .clip(CircleShape)
            .border(width = CameraSpacing.xs, color = CameraShutterWhite, shape = CircleShape)
            .clickable { if (isRecording) onStopRecording() else onStartRecording() },
        contentAlignment = Alignment.Center
    ) {
        if (isRecording) {
            Box(
                modifier = Modifier
                    .size(OUTER_DIAMETER - SQUARE_INSET)
                    .clip(RoundedCornerShape(SQUARE_CORNER))
                    .background(CameraRecordRed)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(OUTER_DIAMETER - CIRCLE_INSET)
                    .clip(CircleShape)
                    .background(CameraRecordRed)
            )
        }
    }
}
