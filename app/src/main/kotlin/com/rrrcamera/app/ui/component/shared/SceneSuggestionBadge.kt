package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.data.model.SceneType
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.ui.theme.CameraSurfaceVariant

/**
 * Only LOW_LIGHT and PORTRAIT_SUBJECT render — those are the two
 * categories with a real destination (a mode this app actually has).
 * FOOD/LANDSCAPE/TEXT_DOCUMENT/MACRO are still detected and logged (see
 * SceneClassifier) but have no concrete action defined for them yet, so
 * showing a badge that looks tappable with nothing real behind it would be
 * dishonest UI — silence is the correct behavior for those until a real
 * destination (e.g. a filter suggestion) is designed.
 *
 * A suggestion, never an automatic mode switch — same pattern as
 * PhotoModeIndicator. Tapping the label acts on it; the × dismisses it
 * without acting.
 */
@Composable
fun SceneSuggestionBadge(
    scene: SceneType,
    onAcceptMode: (CaptureMode) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val suggestion = sceneToSuggestion(scene) ?: return
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(CameraSurfaceVariant.copy(alpha = 0.85f))
    ) {
        Text(
            text = suggestion.label,
            color = CameraAccent,
            fontSize = 12.sp,
            modifier = Modifier
                .clickable { onAcceptMode(suggestion.mode) }
                .padding(horizontal = 10.dp, vertical = 6.dp)
        )
        Text(
            text = "×",
            color = CameraOnSurface,
            fontSize = 14.sp,
            modifier = Modifier
                .clickable(onClick = onDismiss)
                .padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

private data class Suggestion(val label: String, val mode: CaptureMode)

private fun sceneToSuggestion(scene: SceneType): Suggestion? = when (scene) {
    SceneType.LOW_LIGHT -> Suggestion("Try Night mode", CaptureMode.NIGHT)
    SceneType.PORTRAIT_SUBJECT -> Suggestion("Try Portrait mode", CaptureMode.PORTRAIT)
    else -> null
}
