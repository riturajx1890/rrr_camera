package com.rrrcamera.app.profiles.darkmacro

import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.core.tuning.FilterTuningConstants
import com.rrrcamera.app.profiles.BaseFilter

/**
 * AGC p3 — sat=1.13, brightness=0.093, vignette 0.3->1.19 (real, rendered —
 * see FilterRenderer.applyProfile). AGC's HDR=0.5 (multi-frame bracketing)
 * is NOT modeled — that's a fundamentally different feature (frame merge
 * during capture, not a post-process color pass) and out of scope here.
 */
object DarkMacroProfile : BaseFilter {
    override val id: String = "dark_macro"
    override val name: String = "Dark Macro"
    override val isPremium: Boolean = true
    override val profile: FilterProfile = FilterTuningConstants.DARK_MACRO
    override val lutAsset: String = "luts/dark_macro.cube"
}
