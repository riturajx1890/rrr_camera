package com.rrrcamera.app.ui.screen

/** Minimum height of the bottom panel (mode bar + shutter row + breathing room), excluding the nav-bar inset. */
internal const val BOTTOM_PANEL_MIN_HEIGHT_DP = 172f

/** Default top-bar height used until the real bar has been measured. */
internal const val DEFAULT_TOP_BAR_HEIGHT_DP = 64f

/**
 * Where the stock-camera (Pixel/Samsung-style) photo layout places things, all in dp
 * from the top of the screen.
 *
 * @property viewfinderTop top edge of the 4:3 preview.
 * @property viewfinderHeight preview height — always exactly width × 4/3.
 * @property controlsTop top edge of the bottom panel (mode bar + shutter row). If this is
 *   above the preview's bottom edge, the panel overlaps the preview.
 * @property overlayTopInset how much of the preview's top is covered by the status bar + top
 *   bar, so top-anchored badges can sit just below it.
 */
internal data class CameraLayoutSpec(
    val viewfinderTop: Float,
    val viewfinderHeight: Float,
    val controlsTop: Float,
    val overlayTopInset: Float
) {
    val viewfinderBottom: Float get() = viewfinderTop + viewfinderHeight

    /** Height of the part of the preview that isn't hidden behind the bottom panel. */
    val visibleViewfinderHeight: Float get() = minOf(viewfinderBottom, controlsTop) - viewfinderTop
}

/**
 * The preview is always full-width 4:3. Where possible it sits below a solid top bar, and
 * the bottom panel gets whatever space is left. On shorter screens the preview first slides
 * up under the (floating) top bar, then — only if it still doesn't fit — the bottom panel
 * overlaps the preview's lower edge. The preview is never squeezed and the controls are
 * never pushed off-screen.
 */
internal fun computeCameraLayout(
    screenWidth: Float,
    screenHeight: Float,
    statusBarHeight: Float,
    navBarHeight: Float,
    topBarHeight: Float = DEFAULT_TOP_BAR_HEIGHT_DP,
    bottomPanelMinHeight: Float = BOTTOM_PANEL_MIN_HEIGHT_DP
): CameraLayoutSpec {
    if (screenWidth <= 0f || screenHeight <= 0f) return CameraLayoutSpec(0f, 0f, 0f, 0f)

    val viewfinderHeight = screenWidth * 4f / 3f
    val bottomReserve = bottomPanelMinHeight + navBarHeight
    val idealTop = statusBarHeight + topBarHeight

    val viewfinderTop = if (idealTop + viewfinderHeight + bottomReserve <= screenHeight) {
        idealTop
    } else {
        (screenHeight - bottomReserve - viewfinderHeight).coerceIn(0f, idealTop)
    }
    val controlsTop = minOf(viewfinderTop + viewfinderHeight, screenHeight - bottomReserve).coerceAtLeast(0f)

    return CameraLayoutSpec(
        viewfinderTop = viewfinderTop,
        viewfinderHeight = viewfinderHeight,
        controlsTop = controlsTop,
        overlayTopInset = (idealTop - viewfinderTop).coerceAtLeast(0f)
    )
}
