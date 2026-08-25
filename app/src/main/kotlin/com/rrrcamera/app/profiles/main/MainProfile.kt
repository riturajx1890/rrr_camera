package com.rrrcamera.app.profiles.main

import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.core.tuning.FilterTuningConstants
import com.rrrcamera.app.profiles.BaseFilter

/** Neutral baseline — contrastBlack=0.85 is a real (mild) reduction from the AGC data, not pure identity. */
object MainProfile : BaseFilter {
    override val id: String = "main"
    override val name: String = "Main"
    override val isPremium: Boolean = false
    override val profile: FilterProfile = FilterTuningConstants.MAIN
    override val lutAsset: String = "luts/neutral.cube"
}
