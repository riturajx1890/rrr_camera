package com.rrrcamera.app.ui.screen

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.ui.component.photo.PhotoControlsBar
import com.rrrcamera.app.ui.component.photo.PhotoModeIndicator
import com.rrrcamera.app.ui.component.photo.PhotoShutter
import com.rrrcamera.app.ui.component.night.NightExposureBar
import com.rrrcamera.app.ui.component.night.NightShutter
import com.rrrcamera.app.ui.component.portrait.PortraitBokehSlider
import com.rrrcamera.app.ui.component.portrait.PortraitDepthOverlay
import com.rrrcamera.app.ui.component.portrait.PortraitShutter
import com.rrrcamera.app.ui.component.shared.FilterStrip
import com.rrrcamera.app.ui.component.shared.FlipCameraButton
import com.rrrcamera.app.ui.component.shared.FocusRing
import com.rrrcamera.app.ui.component.shared.GalleryThumbnail
import com.rrrcamera.app.ui.component.shared.GridOverlay
import com.rrrcamera.app.ui.component.shared.ModeBar
import com.rrrcamera.app.ui.component.shared.SceneSuggestionBadge
import com.rrrcamera.app.ui.component.shared.Viewfinder
import com.rrrcamera.app.ui.component.shared.ZoomBar
import com.rrrcamera.app.ui.component.shared.ZoomLevelIndicator
import com.rrrcamera.app.ui.component.video.VideoControlsBar
import com.rrrcamera.app.ui.component.video.VideoResolutionPicker
import com.rrrcamera.app.ui.component.video.VideoShutter
import com.rrrcamera.app.ui.theme.CameraBackground
import com.rrrcamera.app.ui.theme.CameraOnSurface
import com.rrrcamera.app.viewmodel.CameraViewModel
import com.rrrcamera.app.viewmodel.FilterViewModel
import com.rrrcamera.app.viewmodel.VideoViewModel

@Composable
fun CameraScreen(
    cameraViewModel: CameraViewModel,
    videoViewModel: VideoViewModel,
    filterViewModel: FilterViewModel,
    onNavigateToGallery: () -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isCapturing by cameraViewModel.isCapturing.collectAsStateWithLifecycle()
    val config by cameraViewModel.config.collectAsStateWithLifecycle()
    val settings by cameraViewModel.settings.collectAsStateWithLifecycle()
    val isRecording by videoViewModel.isRecording.collectAsStateWithLifecycle()
    val recordingDurationMillis by videoViewModel.recordingDurationMillis.collectAsStateWithLifecycle()
    val lastCapturedPhoto by cameraViewModel.lastCapturedPhoto.collectAsStateWithLifecycle()
    val lastRecordedVideo by videoViewModel.lastRecordedVideo.collectAsStateWithLifecycle()
    val selectedFilter by filterViewModel.selectedFilter.collectAsStateWithLifecycle()
    val isPremiumUser by filterViewModel.isPremiumUser.collectAsStateWithLifecycle()
    val bokehIntensity by cameraViewModel.bokehIntensity.collectAsStateWithLifecycle()
    val portraitDepthPreview by cameraViewModel.lastPortraitDepthPreview.collectAsStateWithLifecycle()
    val nightFrameCount by cameraViewModel.nightFrameCount.collectAsStateWithLifecycle()
    val detectedScene by cameraViewModel.detectedScene.collectAsStateWithLifecycle()

    val lastMedia = remember(lastCapturedPhoto, lastRecordedVideo) {
        val photo = lastCapturedPhoto
        val video = lastRecordedVideo
        when {
            photo == null -> video
            video == null -> photo
            photo.dateTakenMillis >= video.dateTakenMillis -> photo
            else -> video
        }
    }

    // The resolution/fps picker floats over the live Video preview (see
    // VideoResolutionPicker) rather than living inside VideoControlsBar, so
    // its open/closed state lives here. Force-closed once recording starts
    // or the user leaves Video mode, matching the old in-bar behavior.
    var pickerExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(isRecording, config.mode) {
        if (isRecording || config.mode != CaptureMode.VIDEO) pickerExpanded = false
    }

    // Tap-to-focus ring position, in the Viewfinder's own pixel space —
    // cleared once FocusRing's animation finishes. Only one Viewfinder is
    // ever composed at a time (Photo/Portrait XOR Video), so a single
    // shared slot is enough.
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }
    // Zoom ticks for ZoomBar: on a real multi-lens device (config.
    // availableZoomRatios has more than the [1x] fallback — see
    // LensCrossoverDetector), these are the device's actual physical lens
    // ratios, e.g. [0.6, 1, 2]. Otherwise fall back to a plain digital 2x
    // tap target when the bound single lens' own zoomState supports it.
    val zoomTicks = if (config.availableZoomRatios.size > 1) {
        config.availableZoomRatios
    } else if (config.zoomMaxRatio >= 1.9f) {
        listOf(1f, 2f)
    } else {
        listOf(1f)
    }

    Box(modifier = modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CameraBackground)
    ) {
        when (config.mode) {
            CaptureMode.VIDEO -> VideoControlsBar(
                selectedQuality = config.videoQuality,
                selectedFps = config.videoFps,
                stabilizationEnabled = config.stabilizationEnabled,
                isRecording = isRecording,
                recordingDurationMillis = recordingDurationMillis,
                onTogglePicker = { pickerExpanded = !pickerExpanded },
                onStabilizationClick = cameraViewModel::toggleStabilization,
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
            )
            CaptureMode.PORTRAIT -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CameraBackground)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                PortraitBokehSlider(
                    intensity = bokehIntensity,
                    onIntensityChange = cameraViewModel::setBokehIntensity
                )
            }
            CaptureMode.NIGHT -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CameraBackground)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                NightExposureBar(
                    selectedFrameCount = nightFrameCount,
                    onFrameCountSelected = cameraViewModel::setNightFrameCount
                )
            }
            else -> PhotoControlsBar(
                flashMode = config.flashMode,
                photoTimerSeconds = settings.timerSeconds,
                exposureCompensation = config.exposureCompensation,
                hdrMode = settings.hdrMode,
                onFlashClick = cameraViewModel::cycleFlashMode,
                onTimerClick = cameraViewModel::cyclePhotoTimer,
                onExposureChange = cameraViewModel::setExposureCompensation,
                onHdrClick = cameraViewModel::cycleHdrMode,
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
            )
        }

        if (config.mode == CaptureMode.VIDEO) {
            // Video: the live preview is one continuous full-bleed layer —
            // no black rectangle between it and the controls. Grid, zoom,
            // mode selector, gallery, record button and flip all float as
            // overlays directly on top of the camera feed.
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                Viewfinder(
                    cameraViewModel = cameraViewModel,
                    modifier = Modifier.fillMaxSize(),
                    onFocusTap = { focusTapOffset = it }
                )
                if (settings.gridEnabled) {
                    GridOverlay(modifier = Modifier.fillMaxSize())
                }
                focusTapOffset?.let { pos ->
                    FocusRing(centerPx = pos, onFinished = { focusTapOffset = null })
                }
                ZoomLevelIndicator(zoomRatio = config.zoomRatio, modifier = Modifier.align(Alignment.Center))

                if (pickerExpanded) {
                    VideoResolutionPicker(
                        selectedQuality = config.videoQuality,
                        selectedFps = config.videoFps,
                        onQualitySelected = cameraViewModel::setVideoQuality,
                        onFpsSelected = cameraViewModel::setVideoFps,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }

                // Subtle readability scrim behind the floating controls only
                // — never a solid black panel — so the preview stays visible
                // underneath, per the corrected Video UI spec.
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))
                            )
                        )
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(bottom = 48.dp, top = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ZoomBar(
                        currentRatio = config.zoomRatio,
                        ticks = zoomTicks,
                        onTickSelected = cameraViewModel::setZoomRatio,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    ModeBar(
                        selectedMode = config.mode,
                        onModeSelected = cameraViewModel::selectMode,
                        isRecording = isRecording,
                        modifier = Modifier.padding(bottom = 16.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GalleryThumbnail(lastMediaUri = lastMedia?.uri, onClick = onNavigateToGallery)
                        VideoShutter(
                            onStartRecording = videoViewModel::startRecording,
                            onStopRecording = videoViewModel::stopRecording,
                            isRecording = isRecording
                        )
                        FlipCameraButton(onClick = cameraViewModel::flipCamera, enabled = !isRecording)
                    }
                }
            }
        } else {
            // Photo and Portrait share this layout: the preview is boxed to
            // the actual capture ratio (4:3, matching CameraEngine's
            // ResolutionSelector) and centered above a separate black
            // control panel — there IS a hard boundary between preview and
            // controls here, unlike Video's full-bleed overlay style.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(animationSpec = tween(250))
                        .aspectRatio(3f / 4f)
                ) {
                    Viewfinder(
                        cameraViewModel = cameraViewModel,
                        modifier = Modifier.fillMaxSize(),
                        onFocusTap = { focusTapOffset = it }
                    )
                    if (settings.gridEnabled) {
                    GridOverlay(modifier = Modifier.fillMaxSize())
                }
                    if (config.mode == CaptureMode.PORTRAIT) {
                        PortraitDepthOverlay(
                            depthPreview = portraitDepthPreview,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                        )
                    } else if (config.mode == CaptureMode.PHOTO) {
                        // Night doesn't run through FilterRenderer either
                        // (classical multi-frame merge — see
                        // CaptureNightUseCase), so there's nothing this
                        // indicator would meaningfully show there.
                        PhotoModeIndicator(
                            filterName = selectedFilter?.name,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                        )
                    }
                    focusTapOffset?.let { pos ->
                        FocusRing(centerPx = pos, onFinished = { focusTapOffset = null })
                    }
                    ZoomLevelIndicator(zoomRatio = config.zoomRatio, modifier = Modifier.align(Alignment.Center))
                    ZoomBar(
                        currentRatio = config.zoomRatio,
                        ticks = zoomTicks,
                        onTickSelected = cameraViewModel::setZoomRatio,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 8.dp)
                    )
                    // Suggestion for the *next* still shot, not this one —
                    // see DetectSceneUseCase for why it isn't live/predictive.
                    SceneSuggestionBadge(
                        scene = detectedScene,
                        onAcceptMode = cameraViewModel::acceptSceneSuggestion,
                        onDismiss = cameraViewModel::dismissSceneSuggestion,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 48.dp, top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Filters apply at capture time (FilterRenderer runs on the
                // saved photo, not the live feed) and Portrait doesn't run
                // through FilterRenderer at all (its own segmentation +
                // depth + blur pipeline — see CapturePortraitUseCase), so
                // the strip is Photo-only.
                if (config.mode == CaptureMode.PHOTO) {
                    FilterStrip(
                        filters = filterViewModel.filterList,
                        selectedFilter = selectedFilter,
                        isPremiumUser = isPremiumUser,
                        onFilterSelected = filterViewModel::selectFilter,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                }
                ModeBar(
                    selectedMode = config.mode,
                    onModeSelected = cameraViewModel::selectMode,
                    isRecording = isRecording,
                    modifier = Modifier.padding(bottom = 16.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GalleryThumbnail(lastMediaUri = lastMedia?.uri, onClick = onNavigateToGallery)
                    when (config.mode) {
                        CaptureMode.PORTRAIT -> PortraitShutter(
                            onCapture = cameraViewModel::capturePortraitPhoto,
                            isCapturing = isCapturing
                        )
                        CaptureMode.NIGHT -> NightShutter(
                            onCapture = cameraViewModel::captureNightPhoto,
                            isCapturing = isCapturing
                        )
                        else -> PhotoShutter(
                            onCapture = { cameraViewModel.capturePhoto(selectedFilter) },
                            isCapturing = isCapturing
                        )
                    }
                    FlipCameraButton(onClick = cameraViewModel::flipCamera, enabled = !isRecording)
                }
            }
        }
    }

        IconButton(
            onClick = onNavigateToSettings,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.statusBars)
        ) {
            Icon(imageVector = Icons.Filled.Settings, contentDescription = "Settings", tint = CameraOnSurface)
        }
    }
}
