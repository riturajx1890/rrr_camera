package com.rrrcamera.app.ui.component.settings.photo

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.rrrcamera.app.ui.component.settings.shared.SettingsToggleRow

private val LOCATION_PERMISSIONS = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)

/**
 * "Save location" (image-quality plan Q3.3). Off by default; turning it on
 * asks for location first and only switches on if some access is granted —
 * approximate location is enough for a photo tag.
 */
@Composable
fun LocationSetting(enabled: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.any { it }) onToggle(true)
    }
    SettingsToggleRow(
        title = "Save location",
        checked = enabled,
        onCheckedChange = { wanted ->
            val granted = LOCATION_PERMISSIONS.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
            when {
                !wanted -> onToggle(false)
                granted -> onToggle(true)
                else -> request.launch(LOCATION_PERMISSIONS)
            }
        },
        modifier = modifier
    )
}
