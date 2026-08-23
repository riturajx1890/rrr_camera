package com.rrrcamera.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.rrrcamera.app.core.constants.AppRoutes
import com.rrrcamera.app.ui.screen.CameraScreen
import com.rrrcamera.app.viewmodel.CameraViewModel

@Composable
fun RRRNavHost(
    cameraViewModel: CameraViewModel,
    modifier: Modifier = Modifier
) {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = AppRoutes.CAMERA,
        modifier = modifier
    ) {
        composable(AppRoutes.CAMERA) {
            CameraScreen(cameraViewModel = cameraViewModel)
        }
    }
}
