package com.rrrcamera.app.profiles.pink

import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.core.tuning.FilterTuningConstants
import com.rrrcamera.app.profiles.BaseFilter

/** AGC p8 — sat=1.05, contrastBlack=1.90, soft pink hue shift, pastel skin tones. */
object PinkProfile : BaseFilter {
    override val id: String = "pink"
    override val name: String = "Pink"
    override val isPremium: Boolean = true
    override val profile: FilterProfile = FilterTuningConstants.PINK
    override val lutAsset: String = "luts/pink.cube"
}
