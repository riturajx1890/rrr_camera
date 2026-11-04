package com.rrrcamera.app.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrrcamera.app.camera.session.CameraFailure
import com.rrrcamera.app.camera.session.CameraUiStatus
import com.rrrcamera.app.data.model.CaptureMode
import com.rrrcamera.app.domain.usecase.isLook
import com.rrrcamera.app.ui.component.night.NightExposureBar
import com.rrrcamera.app.ui.component.photo.PhotoControlsBar
import com.rrrcamera.app.ui.component.photo.PhotoModeIndicator
import com.rrrcamera.app.ui.component.portrait.PortraitBokehSlider
import com.rrrcamera.app.ui.component.portrait.PortraitDepthOverlay
import com.rrrcamera.app.ui.component.shared.AeAfLockBadge
import com.rrrcamera.app.ui.component.shared.FilterSelectorSheet
import com.rrrcamera.app.ui.component.shared.FlipCameraButton
import com.rrrcamera.app.ui.component.shared.FocusRing
import com.rrrcamera.app.ui.component.shared.GalleryThumbnail
import com.rrrcamera.app.ui.component.shared.GridOverlay
import com.rrrcamera.app.ui.component.shared.LockedFocusRing
import com.rrrcamera.app.ui.component.shared.ManualFocusSlider
import com.rrrcamera.app.ui.component.shared.ModeBar
import com.rrrcamera.app.ui.component.shared.modeSwipe
import com.rrrcamera.app.ui.component.shared.SceneSuggestionBadge
import com.rrrcamera.app.ui.component.shared.SettingsBottomSheet
import com.rrrcamera.app.ui.component.shared.StillShutter
import com.rrrcamera.app.ui.component.shared.VerticalExposureSlider
import com.rrrcamera.app.ui.component.shared.Viewfinder
import com.rrrcamera.app.ui.component.shared.ZoomBar
import com.rrrcamera.app.ui.component.shared.ZoomLevelIndicator
import com.rrrcamera.app.ui.component.video.VideoControlsBar
import com.rrrcamera.app.ui.component.video.VideoResolutionPicker
import com.rrrcamera.app.ui.component.video.VideoShutter
import com.rrrcamera.app.ui.theme.CameraAccent
import com.rrrcamera.app.ui.theme.CameraAlpha
import com.rrrcamera.app.ui.theme.CameraBackground
import com.rrrcamera.app.ui.theme.CameraRadius
import com.rrrcamera.app.ui.theme.CameraSize
import com.rrrcamera.app.ui.theme.CameraSpacing
import com.rrrcamera.app.ui.theme.CameraText
import com.rrrcamera.app.viewmodel.CameraViewModel
import com.rrrcamera.app.viewmodel.FilterViewModel
import com.rrrcamera.app.viewmodel.SettingsViewModel
import com.rrrcamera.app.viewmodel.VideoViewModel
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(
    cameraViewModel: CameraViewModel,
    videoViewModel: VideoViewModel,
    filterViewModel: FilterViewModel,
    settingsViewModel: SettingsViewModel,
    onNavigateToGallery: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isAcquiring by cameraViewModel.isAcquiring.collectAsStateWithLifecycle()
    val canShoot by cameraViewModel.canShoot.collectAsStateWithLifecycle()
    val processingCount by cameraViewModel.processingCount.collectAsStateWithLifecycle()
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
    val isFocusLocked by cameraViewModel.isFocusLocked.collectAsStateWithLifecycle()
    val isManualFocus by cameraViewModel.isManualFocus.collectAsStateWithLifecycle()
    val focusDistance by cameraViewModel.focusDistance.collectAsStateWithLifecycle()
    val cameraStatus by cameraViewModel.cameraStatus.collectAsStateWithLifecycle()
    val captureError by cameraViewModel.captureError.collectAsStateWithLifecycle()
    val recordingError by videoViewModel.recordingError.collectAsStateWithLifecycle()
    // Flip, mode switch and gallery would tear the session down while frames are
    // being taken or a video records. Processing a shot needs no camera: they stay usable.
    val isBusy = isAcquiring || isRecording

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

    var pickerExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(isRecording, config.mode) {
        if (isRecording || config.mode != CaptureMode.VIDEO) pickerExpanded = false
    }

    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }
    var lockedFocusOffset by remember { mutableStateOf<Offset?>(null) }
    var isExposureSliderOpen by remember { mutableStateOf(false) }

    // Pass the device's real physical-lens ratios straight through; the zoom
    // pill derives its presets (UW / 1x / 2x / tele + 2×tele) from them — see
    // buildZoomPresets.
    val zoomTicks = config.availableZoomRatios.ifEmpty { listOf(1f) }

    val filterSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    var showFilterSheet by remember { mutableStateOf(false) }
    val settingsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    var showSettingsSheet by remember { mutableStateOf(false) }

    if (showFilterSheet) {
        FilterSelectorSheet(
            filters = filterViewModel.filterList,
            selectedFilter = selectedFilter,
            isPremiumUser = isPremiumUser,
            onFilterSelected = filterViewModel::selectFilter,
            onDismiss = { showFilterSheet = false },
            sheetState = filterSheetState
        )
    }
    if (showSettingsSheet) {
        SettingsBottomSheet(
            settingsViewModel = settingsViewModel,
            onDismiss = { showSettingsSheet = false },
            sheetState = settingsSheetState
        )
    }

    val topBar: @Composable (Modifier) -> Unit = { barModifier ->
        when (config.mode) {
            CaptureMode.VIDEO -> VideoControlsBar(
                selectedQuality = config.videoQuality,
                selectedFps = config.videoFps,
                stabilizationEnabled = config.stabilizationEnabled,
                isRecording = isRecording,
                recordingDurationMillis = recordingDurationMillis,
                onTogglePicker = { pickerExpanded = !pickerExpanded },
                onStabilizationClick = cameraViewModel::toggleStabilization,
                modifier = barModifier
            )
            CaptureMode.PORTRAIT -> Column(modifier = barModifier.padding(horizontal = CameraSpacing.lg, vertical = CameraSpacing.sm)) {
                PortraitBokehSlider(
                    intensity = bokehIntensity,
                    onIntensityChange = cameraViewModel::setBokehIntensity
                )
            }
            CaptureMode.NIGHT -> Column(modifier = barModifier.padding(horizontal = CameraSpacing.lg, vertical = CameraSpacing.sm)) {
                NightExposureBar(
                    selectedFrameCount = nightFrameCount,
                    onFrameCountSelected = cameraViewModel::setNightFrameCount,
                    enabled = !isBusy
                )
            }
            else -> PhotoControlsBar(
                flashMode = config.flashMode,
                photoTimerSeconds = settings.timerSeconds,
                hdrMode = settings.hdrMode,
                onFlashClick = cameraViewModel::cycleFlashMode,
                onTimerClick = cameraViewModel::cyclePhotoTimer,
                onHdrClick = cameraViewModel::cycleHdrMode,
                onFilterClick = { showFilterSheet = true },
                onSettingsClick = { showSettingsSheet = true },
                modifier = barModifier
            )
        }
    }

    if (config.mode == CaptureMode.VIDEO) {
        // Height of the bottom panel (zoom bar, mode bar, shutter row) — the
        // exposure/focus toggles sit just above it instead of underneath the
        // gallery thumbnail and flip button.
        val videoDensity = LocalDensity.current
        var videoPanelHeight by remember { mutableStateOf(0.dp) }
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(CameraBackground)
        ) {
            topBar(
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
            )
            BoxWithConstraints(modifier = Modifier.fillMaxWidth().weight(1f)) {
                // 16:9 frame right below the top bar, like the stock camera —
                // it used to fill the whole remaining height. The controls
                // panel below overlays the frame's bottom edge.
                val (previewWidth, previewHeight) = fitPreview(maxWidth.value, maxHeight.value, VIDEO_PREVIEW_HEIGHT_PER_WIDTH)
                val panelOverlap = (videoPanelHeight - (maxHeight - previewHeight.dp)).coerceAtLeast(0.dp)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .size(previewWidth.dp, previewHeight.dp)
                        .modeSwipe(enabled = !isBusy, currentMode = config.mode, onModeSelected = cameraViewModel::selectMode)
                ) {
                    Viewfinder(
                        cameraViewModel = cameraViewModel,
                        modifier = Modifier.fillMaxSize(),
                        onFocusTap = { focusTapOffset = it; lockedFocusOffset = null },
                        onFocusLongPress = { lockedFocusOffset = it; focusTapOffset = null }
                    )
                    if (settings.gridEnabled) {
                        GridOverlay(modifier = Modifier.fillMaxSize())
                    }
                    ViewfinderOverlayContent(
                        config = config,
                        isFocusLocked = isFocusLocked,
                        isManualFocus = isManualFocus,
                        focusDistance = focusDistance,
                        isExposureSliderOpen = isExposureSliderOpen,
                        cameraStatus = cameraStatus,
                        onRetryCamera = cameraViewModel::retryCamera,
                        errorMessage = captureError ?: recordingError,
                        onDismissError = { cameraViewModel.dismissCaptureError(); videoViewModel.dismissRecordingError() },
                        focusTapOffset = focusTapOffset,
                        lockedFocusOffset = lockedFocusOffset,
                        onFocusRingFinished = { focusTapOffset = null },
                        onUnlockFocus = { cameraViewModel.unlockFocus(); lockedFocusOffset = null },
                        onToggleExposureSlider = { isExposureSliderOpen = !isExposureSliderOpen },
                        onExposureChange = cameraViewModel::setExposureCompensation,
                        onManualFocusChange = cameraViewModel::setFocusDistance,
                        onDisableManualFocus = cameraViewModel::disableManualFocus,
                        showZoomBar = false,
                        bottomInset = panelOverlap
                    )
                }

                if (isRecording) {
                    Text(
                        text = formatDuration(recordingDurationMillis),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        style = CameraText.body,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = CameraSpacing.lg)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(CameraRadius.sm))
                            .background(Color.Black.copy(alpha = CameraAlpha.scrim))
                            .padding(horizontal = CameraSpacing.sm, vertical = CameraSpacing.xs)
                    )
                }

                if (pickerExpanded) {
                    VideoResolutionPicker(
                        selectedQuality = config.videoQuality,
                        selectedFps = config.videoFps,
                        onQualitySelected = cameraViewModel::setVideoQuality,
                        onFpsSelected = cameraViewModel::setVideoFps,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .onSizeChanged { videoPanelHeight = with(videoDensity) { it.height.toDp() } }
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = CameraAlpha.busy))
                            )
                        )
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(bottom = CameraSpacing.xxxl, top = CameraSpacing.xxl),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ZoomBar(
                        currentRatio = config.zoomRatio,
                        ticks = zoomTicks,
                        minZoom = config.zoomMinRatio,
                        maxZoom = config.zoomMaxRatio,
                        onZoomChanged = cameraViewModel::setZoomRatio,
                        modifier = Modifier.padding(bottom = CameraSpacing.md)
                    )
                    ModeBar(
                        selectedMode = config.mode,
                        onModeSelected = cameraViewModel::selectMode,
                        isLocked = isBusy,
                        modifier = Modifier.padding(bottom = CameraSpacing.lg)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = CameraSpacing.xxl),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GalleryThumbnail(lastMediaUri = lastMedia?.uri, isProcessing = false, onClick = onNavigateToGallery, enabled = !isBusy)
                        VideoShutter(
                            onStartRecording = videoViewModel::startRecording,
                            onStopRecording = videoViewModel::stopRecording,
                            isRecording = isRecording
                        )
                        FlipCameraButton(onClick = cameraViewModel::flipCamera, enabled = !isBusy)
                    }
                }
            }
        }
        return
    }

    // Photo / Portrait / Night — stock-camera layout: full-width 4:3 preview, floating top
    // bar, bottom panel takes the remaining height (see computeCameraLayout).
    val density = LocalDensity.current
    val statusBarHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarHeight = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var topBarHeightDp by remember { mutableFloatStateOf(DEFAULT_TOP_BAR_HEIGHT_DP) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(CameraBackground)
    ) {
        val spec = computeCameraLayout(
            screenWidth = maxWidth.value,
            screenHeight = maxHeight.value,
            statusBarHeight = statusBarHeight.value,
            navBarHeight = navBarHeight.value,
            topBarHeight = topBarHeightDp
        )
        val overlayTopPadding = spec.overlayTopInset.dp + CameraSpacing.sm

        Box(
            modifier = Modifier
                .offset(y = spec.viewfinderTop.dp)
                .fillMaxWidth()
                .height(spec.viewfinderHeight.dp)
                .modeSwipe(enabled = !isBusy, currentMode = config.mode, onModeSelected = cameraViewModel::selectMode)
        ) {
            Viewfinder(
                cameraViewModel = cameraViewModel,
                modifier = Modifier.fillMaxSize(),
                // What the shot will look like; Main is the camera's own rendering (no pass).
                previewFilter = selectedFilter?.takeIf { it.isLook() }?.profile,
                onFocusTap = { focusTapOffset = it; lockedFocusOffset = null },
                onFocusLongPress = { lockedFocusOffset = it; focusTapOffset = null }
            )
            if (settings.gridEnabled) {
                GridOverlay(modifier = Modifier.fillMaxSize())
            }
        }

        // Same origin as the preview (so focus-ring tap offsets line up) but only as tall as
        // the part of it the bottom panel doesn't cover, so bottom-anchored controls stay visible.
        Box(
            modifier = Modifier
                .offset(y = spec.viewfinderTop.dp)
                .fillMaxWidth()
                .height(spec.visibleViewfinderHeight.dp)
        ) {
            if (config.mode == CaptureMode.PORTRAIT) {
                PortraitDepthOverlay(
                    depthPreview = portraitDepthPreview,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = CameraSpacing.sm, top = overlayTopPadding)
                )
            } else if (config.mode == CaptureMode.PHOTO) {
                PhotoModeIndicator(
                    filterName = selectedFilter?.name,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = CameraSpacing.sm, top = overlayTopPadding)
                )
            }

            ViewfinderOverlayContent(
                config = config,
                isFocusLocked = isFocusLocked,
                isManualFocus = isManualFocus,
                focusDistance = focusDistance,
                isExposureSliderOpen = isExposureSliderOpen,
                cameraStatus = cameraStatus,
                onRetryCamera = cameraViewModel::retryCamera,
                errorMessage = captureError ?: recordingError,
                onDismissError = { cameraViewModel.dismissCaptureError(); videoViewModel.dismissRecordingError() },
                focusTapOffset = focusTapOffset,
                lockedFocusOffset = lockedFocusOffset,
                onFocusRingFinished = { focusTapOffset = null },
                onUnlockFocus = { cameraViewModel.unlockFocus(); lockedFocusOffset = null },
                onToggleExposureSlider = { isExposureSliderOpen = !isExposureSliderOpen },
                onExposureChange = cameraViewModel::setExposureCompensation,
                onManualFocusChange = cameraViewModel::setFocusDistance,
                onDisableManualFocus = cameraViewModel::disableManualFocus,
                showZoomBar = true,
                zoomTicks = zoomTicks,
                onZoomChanged = cameraViewModel::setZoomRatio,
                topInset = overlayTopPadding
            )

            SceneSuggestionBadge(
                scene = detectedScene,
                onAcceptMode = cameraViewModel::acceptSceneSuggestion,
                onDismiss = cameraViewModel::dismissSceneSuggestion,
                modifier = Modifier.align(Alignment.TopEnd).padding(end = CameraSpacing.sm, top = overlayTopPadding)
            )
        }

        // Floating top bar — the scrim is invisible over the black area above the preview and
        // only shows when the preview has slid up underneath it on shorter screens.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = CameraAlpha.muted), Color.Transparent)
                    )
                )
                .pointerInput(Unit) {}
                .windowInsetsPadding(WindowInsets.statusBars)
                .onSizeChanged { size ->
                    topBarHeightDp = with(density) { size.height.toDp().value }
                }
        ) {
            topBar(Modifier.fillMaxWidth())
        }

        // Bottom panel: everything below the preview. Overlaps the preview (semi-transparent)
        // only when the screen is too short to fit both.
        Column(
            modifier = Modifier
                .offset(y = spec.controlsTop.dp)
                .fillMaxWidth()
                .height(maxHeight - spec.controlsTop.dp)
                .background(
                    if (spec.controlsTop < spec.viewfinderBottom) Color.Black.copy(alpha = CameraAlpha.muted) else CameraBackground
                )
                .pointerInput(Unit) {}
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(top = CameraSpacing.md, bottom = CameraSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly
        ) {
            ModeBar(
                selectedMode = config.mode,
                onModeSelected = cameraViewModel::selectMode,
                isLocked = isBusy
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CameraSpacing.xxl),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GalleryThumbnail(lastMediaUri = lastMedia?.uri, isProcessing = processingCount > 0, onClick = onNavigateToGallery, enabled = !isBusy)
                StillShutter(
                    onCapture = when (config.mode) {
                        CaptureMode.PORTRAIT -> { { cameraViewModel.capturePortraitPhoto(selectedFilter) } }
                        CaptureMode.NIGHT -> { { cameraViewModel.captureNightPhoto(selectedFilter) } }
                        else -> { { cameraViewModel.capturePhoto(selectedFilter) } }
                    },
                    isCapturing = !canShoot
                )
                FlipCameraButton(onClick = cameraViewModel::flipCamera, enabled = !isBusy)
            }
        }
    }
}

/** Shared between the Video and Photo/Portrait/Night viewfinder overlays: zoom level readout, focus rings, AE/AF lock badge, exposure/focus collapsible sliders, and the lens-switch fade — everything that floats directly on top of the live preview regardless of mode. */
@Composable
private fun BoxScope.ViewfinderOverlayContent(
    config: com.rrrcamera.app.data.model.CameraConfig,
    isFocusLocked: Boolean,
    isManualFocus: Boolean,
    focusDistance: Float,
    isExposureSliderOpen: Boolean,
    cameraStatus: CameraUiStatus,
    onRetryCamera: () -> Unit,
    /** Last capture/recording failure, shown until tapped away — it's durable state, so it isn't lost if it happened while nobody was looking. */
    errorMessage: String?,
    onDismissError: () -> Unit,
    focusTapOffset: Offset?,
    lockedFocusOffset: Offset?,
    onFocusRingFinished: () -> Unit,
    onUnlockFocus: () -> Unit,
    onToggleExposureSlider: () -> Unit,
    onExposureChange: (Int) -> Unit,
    onManualFocusChange: (Float) -> Unit,
    onDisableManualFocus: () -> Unit,
    showZoomBar: Boolean,
    zoomTicks: List<Float> = emptyList(),
    onZoomChanged: (Float) -> Unit = {},
    topInset: Dp = CameraSpacing.lg,
    /** Height of whatever panel covers the bottom of this overlay (Video mode's controls) — the toggles are placed above it. */
    bottomInset: Dp = 0.dp
) {
    ZoomLevelIndicator(zoomRatio = config.zoomRatio, modifier = Modifier.align(Alignment.Center))

    if (focusTapOffset != null && !isFocusLocked) {
        FocusRing(centerPx = focusTapOffset, onFinished = onFocusRingFinished)
    }
    if (isFocusLocked && lockedFocusOffset != null) {
        LockedFocusRing(centerPx = lockedFocusOffset, onTap = onUnlockFocus)
    }
    if (isFocusLocked) {
        AeAfLockBadge(modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset))
    }

    if (errorMessage != null) {
        Text(
            text = errorMessage,
            color = Color.White,
            style = CameraText.body,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topInset + CameraSpacing.xxl, start = CameraSpacing.lg, end = CameraSpacing.lg)
                .background(Color.Black.copy(alpha = CameraAlpha.scrimStrong), androidx.compose.foundation.shape.RoundedCornerShape(CameraRadius.pill))
                .clickable(onClick = onDismissError)
                .padding(horizontal = CameraSpacing.lg, vertical = CameraSpacing.sm)
        )
    }

    if (showZoomBar) {
        // Zoom ticks + exposure + manual-focus controls share a single row, evenly spaced.
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = CameraSpacing.lg)
                .padding(bottom = CameraSpacing.xl),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            ExposureControl(
                exposureCompensation = config.exposureCompensation,
                exposureMin = config.exposureMin,
                exposureMax = config.exposureMax,
                exposureStep = config.exposureStep,
                isOpen = isExposureSliderOpen,
                onToggle = onToggleExposureSlider,
                onExposureChange = onExposureChange
            )
            ZoomBar(
                currentRatio = config.zoomRatio,
                ticks = zoomTicks,
                minZoom = config.zoomMinRatio,
                maxZoom = config.zoomMaxRatio,
                onZoomChanged = onZoomChanged
            )
            // Fixed-focus lenses get no manual-focus control (U-Frag.1); the
            // gap keeps the zoom pill centred.
            if (config.supportsManualFocus) {
                FocusControl(
                    isManualFocus = isManualFocus,
                    focusDistance = focusDistance,
                    onToggle = { if (isManualFocus) onDisableManualFocus() else onManualFocusChange(DEFAULT_MANUAL_FOCUS_DISTANCE) },
                    onManualFocusChange = onManualFocusChange
                )
            } else {
                Spacer(Modifier.size(CameraSize.roundControl))
            }
        }
    } else {
        ExposureControl(
            exposureCompensation = config.exposureCompensation,
            exposureMin = config.exposureMin,
            exposureMax = config.exposureMax,
            exposureStep = config.exposureStep,
            isOpen = isExposureSliderOpen,
            onToggle = onToggleExposureSlider,
            onExposureChange = onExposureChange,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = CameraSpacing.lg, bottom = bottomInset + CameraSpacing.md)
        )
        if (config.supportsManualFocus) {
            FocusControl(
                isManualFocus = isManualFocus,
                focusDistance = focusDistance,
                onToggle = { if (isManualFocus) onDisableManualFocus() else onManualFocusChange(DEFAULT_MANUAL_FOCUS_DISTANCE) },
                onManualFocusChange = onManualFocusChange,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = CameraSpacing.lg, bottom = bottomInset + CameraSpacing.md)
            )
        }
    }

    if (cameraStatus != CameraUiStatus.Ready) {
        val canRetry = cameraStatus is CameraUiStatus.Failed && cameraStatus.canRetry
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .then(if (canRetry) Modifier.clickable(onClick = onRetryCamera) else Modifier),
            contentAlignment = Alignment.Center
        ) {
            cameraStatusMessage(cameraStatus)?.let { message ->
                Text(text = message, color = Color.White, style = CameraText.body)
            }
        }
    }
}

/** The overlay text (doc 02 §3.5); none while the camera is just starting. */
private fun cameraStatusMessage(status: CameraUiStatus): String? = when (status) {
    CameraUiStatus.Starting, CameraUiStatus.Ready -> null
    // Comes back on its own once the other app lets go.
    CameraUiStatus.Interrupted -> "Camera in use by another app"
    is CameraUiStatus.Failed -> when {
        status.failure == CameraFailure.DISABLED -> "Camera disabled by device policy"
        status.failure == CameraFailure.PERMISSION -> "Camera permission needed"
        status.canRetry -> "Camera unavailable — tap to retry"
        else -> "Camera unavailable"
    }
}

private const val DEFAULT_MANUAL_FOCUS_DISTANCE = 5f

/** UI-facing brightness/exposure range in EV stops — converted to CONTROL_AE_EXPOSURE_COMPENSATION index units via the device's real CONTROL_AE_COMPENSATION_STEP, since that step size (often 1/3 or 1/6 EV) varies per device and clamping raw index units directly made the slider cover only a sliver of real brightness range on most phones. */
private const val EXPOSURE_UI_MIN_EV = -3
private const val EXPOSURE_UI_MAX_EV = 3

/** Sun-icon toggle + collapsible vertical slider — reset sits just above the slider, only while it's open and off-default. */
@Composable
private fun ExposureControl(
    exposureCompensation: Int,
    exposureMin: Int,
    exposureMax: Int,
    exposureStep: Float,
    isOpen: Boolean,
    onToggle: () -> Unit,
    onExposureChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    ToggleWithSlider(
        isOpen = isOpen,
        showReset = exposureCompensation != 0,
        resetDescription = "Reset exposure",
        onReset = { onExposureChange(0) },
        onToggle = onToggle,
        modifier = modifier,
        slider = { sliderModifier ->
            val step = exposureStep.takeIf { it > 0f } ?: (1f / 3f)
            val sliderMin = (EXPOSURE_UI_MIN_EV / step).roundToInt().coerceIn(exposureMin, exposureMax)
            val sliderMax = (EXPOSURE_UI_MAX_EV / step).roundToInt().coerceIn(exposureMin, exposureMax)
            VerticalExposureSlider(
                value = exposureCompensation,
                min = sliderMin,
                max = sliderMax,
                labelMin = "$EXPOSURE_UI_MIN_EV",
                labelMax = "+$EXPOSURE_UI_MAX_EV",
                onValueChange = onExposureChange,
                modifier = sliderModifier
            )
        },
        toggleContent = {
            Icon(
                imageVector = Icons.Filled.WbSunny,
                contentDescription = "Exposure",
                tint = if (isOpen) Color.Black else Color.White
            )
        }
    )
}

/** Focus-icon toggle + collapsible vertical manual-focus slider — reset sits just above the slider, only while it's open and off-default. */
@Composable
private fun FocusControl(
    isManualFocus: Boolean,
    focusDistance: Float,
    onToggle: () -> Unit,
    onManualFocusChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    ToggleWithSlider(
        isOpen = isManualFocus,
        showReset = focusDistance != DEFAULT_MANUAL_FOCUS_DISTANCE,
        resetDescription = "Reset focus",
        onReset = { onManualFocusChange(DEFAULT_MANUAL_FOCUS_DISTANCE) },
        onToggle = onToggle,
        modifier = modifier,
        slider = { sliderModifier ->
            ManualFocusSlider(
                distance = focusDistance,
                onDistanceChange = onManualFocusChange,
                modifier = sliderModifier
            )
        },
        toggleContent = {
            Icon(
                imageVector = Icons.Filled.CenterFocusStrong,
                contentDescription = "Manual focus",
                tint = if (isManualFocus) Color.Black else Color.White
            )
        }
    )
}

/** Shared layout for ExposureControl / FocusControl: round toggle at the bottom, and while open, the slider above it with a reset button on top (only when [showReset]). */
@Composable
private fun ToggleWithSlider(
    isOpen: Boolean,
    showReset: Boolean,
    resetDescription: String,
    onReset: () -> Unit,
    onToggle: () -> Unit,
    slider: @Composable (Modifier) -> Unit,
    toggleContent: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (isOpen) {
            if (showReset) {
                IconButton(
                    onClick = onReset,
                    modifier = Modifier
                        .size(CameraSize.iconLarge)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = CameraAlpha.scrim))
                ) {
                    Icon(
                        imageVector = Icons.Filled.RestartAlt,
                        contentDescription = resetDescription,
                        tint = Color.White,
                        modifier = Modifier.size(CameraSpacing.lg)
                    )
                }
                Spacer(modifier = Modifier.height(CameraSpacing.xs))
            }
            slider(Modifier.padding(bottom = CameraSpacing.lg))
        }
        IconButton(
            onClick = onToggle,
            modifier = Modifier
                .size(CameraSize.roundControl)
                .clip(CircleShape)
                .background(if (isOpen) CameraAccent else Color.Black.copy(alpha = CameraAlpha.scrim))
        ) {
            toggleContent()
        }
    }
}

private fun formatDuration(millis: Long): String {
    val totalSeconds = millis / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
