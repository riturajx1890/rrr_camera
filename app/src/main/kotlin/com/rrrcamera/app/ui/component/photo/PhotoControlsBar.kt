package com.rrrcamera.app.ui.component.photo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rrrcamera.app.data.model.FlashMode
import com.rrrcamera.app.ui.component.shared.FlashButton
import com.rrrcamera.app.ui.component.shared.FlipCameraButton

@Composable
fun PhotoControlsBar(
    flashMode: FlashMode,
    onFlashClick: () -> Unit,
    onFlipCameraClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        FlashButton(flashMode = flashMode, onClick = onFlashClick)
        FlipCameraButton(onClick = onFlipCameraClick)
    }
}
