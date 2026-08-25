package com.rrrcamera.app.profiles.zeiss

import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.core.tuning.FilterTuningConstants
import com.rrrcamera.app.profiles.BaseFilter

/** AGC p1 — contrastBlack=1.90, cool tones. See assets/luts/zeiss.cube for why the LUT is still a placeholder. */
object ZeissProfile : BaseFilter {
    override val id: String = "zeiss"
    override val name: String = "ZEISS"
    override val isPremium: Boolean = false
    override val profile: FilterProfile = FilterTuningConstants.ZEISS
    override val lutAsset: String = "luts/zeiss.cube"
}
