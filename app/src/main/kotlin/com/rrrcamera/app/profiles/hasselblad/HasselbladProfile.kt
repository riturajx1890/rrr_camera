package com.rrrcamera.app.profiles.hasselblad

import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.core.tuning.FilterTuningConstants
import com.rrrcamera.app.profiles.BaseFilter

/** AGC p6 — sat=1.13, contrastBlack=1.90, rich midtones, neutral WB, medium-format look. */
object HasselbladProfile : BaseFilter {
    override val id: String = "hasselblad"
    override val name: String = "Hasselblad"
    override val isPremium: Boolean = true
    override val profile: FilterProfile = FilterTuningConstants.HASSELBLAD
    override val lutAsset: String = "luts/hasselblad.cube"
}
