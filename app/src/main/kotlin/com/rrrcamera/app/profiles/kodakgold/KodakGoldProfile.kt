package com.rrrcamera.app.profiles.kodakgold

import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.core.tuning.FilterTuningConstants
import com.rrrcamera.app.profiles.BaseFilter

/** AGC p9 — sat=1.19, contrastBlack=2.20, warm. Free — completes the free tier. */
object KodakGoldProfile : BaseFilter {
    override val id: String = "kodak_gold"
    override val name: String = "Kodak Gold"
    override val isPremium: Boolean = false
    override val profile: FilterProfile = FilterTuningConstants.KODAK_GOLD
    override val lutAsset: String = "luts/kodak_gold.cube"
}
