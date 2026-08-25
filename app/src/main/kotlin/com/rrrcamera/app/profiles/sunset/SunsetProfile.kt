package com.rrrcamera.app.profiles.sunset

import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.core.tuning.FilterTuningConstants
import com.rrrcamera.app.profiles.BaseFilter

/** AGC p7 — contrastBlack=2.50 (most extreme in the whole set), brightness=0.11, warm shift. */
object SunsetProfile : BaseFilter {
    override val id: String = "sunset"
    override val name: String = "Sunset"
    override val isPremium: Boolean = true
    override val profile: FilterProfile = FilterTuningConstants.SUNSET
    override val lutAsset: String = "luts/sunset.cube"
}
