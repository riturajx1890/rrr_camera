package com.rrrcamera.app.profiles.jpnstyle

import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.core.tuning.FilterTuningConstants
import com.rrrcamera.app.profiles.BaseFilter

/** AGC p11 — sat=1.19, contrastBlack=1.70, brightness=0.10. Final filter — all 12 now registered. */
object JpnStyleProfile : BaseFilter {
    override val id: String = "jpn_style"
    override val name: String = "JPN Style"
    override val isPremium: Boolean = true
    override val profile: FilterProfile = FilterTuningConstants.JPN_STYLE
    override val lutAsset: String = "luts/jpn_style.cube"
}
