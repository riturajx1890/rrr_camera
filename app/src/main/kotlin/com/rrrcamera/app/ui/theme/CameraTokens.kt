package com.rrrcamera.app.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The camera screen's design values (plan: docs/PLAN_UI_REDESIGN.md, U1).
 * Every camera-screen component takes its spacing, sizes, radii, scrim
 * strengths, timings and text styles from here instead of its own literals,
 * so spacing stays consistent and the look can be tuned in one place.
 */
object CameraSpacing {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val xxxl = 48.dp
}

object CameraSize {
    /** Minimum touch target (Material / Android accessibility guideline). */
    val touchTarget = 48.dp
    val icon = 24.dp
    val iconLarge = 28.dp
    val topBarMinHeight = 64.dp
    val shutter = 76.dp
    /** Inset of the shutter's inner disc from its outer ring. */
    val shutterInset = 12.dp
    val shutterRing = 3.5.dp
    val thumbnail = 40.dp
    /** Round floating toggles on the preview (exposure, manual focus). */
    val roundControl = 40.dp
    val focusRing = 72.dp
    /** Length and thickness of the vertical exposure / manual-focus sliders. */
    val sliderLength = 250.dp
    val sliderThickness = 32.dp
    val modeItemWidth = 100.dp
    val modeBarHeight = 40.dp
    /** Diameter of a single lens-preset circle in the zoom pill (vivo-style). */
    val zoomButton = 36.dp
    val hairline = 1.dp
    val stroke = 1.5.dp
    val strokeBold = 2.dp
}

object CameraRadius {
    val sm = 6.dp
    val md = 12.dp
    val pill = 24.dp
}

/** Alpha values for scrims and de-emphasised content, so translucency is consistent everywhere. */
object CameraAlpha {
    /** Behind floating controls over the preview (zoom pill, badges). */
    const val scrim = 0.5f
    /** Behind text that must stay readable over any scene. */
    const val scrimStrong = 0.7f
    /** Secondary labels (unselected modes). */
    const val muted = 0.6f
    /** Separators and placeholder borders. */
    const val faint = 0.4f
    /** Disabled controls. */
    const val disabled = 0.3f
    /** A pressed / busy shutter disc. */
    const val busy = 0.54f
    /** Subtle outline on dark surfaces. */
    const val outline = 0.12f
    /** Centre of the dark halo behind controls, for readability over bright scenes. */
    const val halo = 0.22f
}

object CameraMotion {
    const val FAST_MS = 150
    const val STANDARD_MS = 250
    /** Mode-carousel colour/scroll animation when the mode changes (bar tap or preview swipe). */
    const val MODE_SWAP_MS = 250
    /** The flip-camera button's spin when tapped. */
    const val FLIP_SPIN_MS = 400
}

/** Text styles for camera chrome. Inter, sized for glanceable labels over a live preview. */
object CameraText {
    /** Tiny tags: timer seconds, "AE/AF LOCK", scene badge. */
    val badge = TextStyle(fontFamily = InterFontFamily, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    /** Control labels: HDR, zoom values, chips. */
    val label = TextStyle(fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    /** Mode names in the carousel. */
    val mode = TextStyle(fontFamily = InterFontFamily, fontSize = 15.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp)
    /** Messages and timers. */
    val body = TextStyle(fontFamily = InterFontFamily, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    /** Large transient read-outs (zoom level in the middle of the preview). */
    val display = TextStyle(fontFamily = InterFontFamily, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
}
