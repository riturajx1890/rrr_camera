package com.rrrcamera.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.rrrcamera.app.core.constants.AppRoutes
import com.rrrcamera.app.ui.screen.CameraScreen
import com.rrrcamera.app.ui.screen.GalleryScreen
import com.rrrcamera.app.ui.screen.SettingsScreen
import com.rrrcamera.app.viewmodel.CameraViewModel
import com.rrrcamera.app.viewmodel.FilterViewModel
import com.rrrcamera.app.viewmodel.GalleryViewModel
import com.rrrcamera.app.viewmodel.SettingsViewModel
import com.rrrcamera.app.viewmodel.VideoViewModel

@Composable
fun RRRNavHost(
    cameraViewModel: CameraViewModel,
    videoViewModel: VideoViewModel,
    filterViewModel: FilterViewModel,
    settingsViewModel: SettingsViewModel,
    galleryViewModel: GalleryViewModel,
    modifier: Modifier = Modifier
) {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = AppRoutes.CAMERA,
        modifier = modifier
    ) {
        composable(AppRoutes.CAMERA) {
            CameraScreen(
                cameraViewModel = cameraViewModel,
                videoViewModel = videoViewModel,
                filterViewModel = filterViewModel,
                onNavigateToGallery = { navController.navigate(AppRoutes.GALLERY) },
                onNavigateToSettings = { navController.navigate(AppRoutes.SETTINGS) }
            )
        }
        composable(AppRoutes.SETTINGS) {
            SettingsScreen(
                settingsViewModel = settingsViewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(AppRoutes.GALLERY) {
            GalleryScreen(
                galleryViewModel = galleryViewModel,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
