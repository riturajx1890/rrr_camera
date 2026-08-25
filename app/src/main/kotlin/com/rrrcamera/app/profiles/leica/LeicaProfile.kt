package com.rrrcamera.app.profiles.leica

import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.core.tuning.FilterTuningConstants
import com.rrrcamera.app.profiles.BaseFilter

/** AGC p4 — sat=1.19, contrastBlack=1.45, warm tones, classic film emulation. */
object LeicaProfile : BaseFilter {
    override val id: String = "leica"
    override val name: String = "Leica"
    override val isPremium: Boolean = true
    override val profile: FilterProfile = FilterTuningConstants.LEICA
    override val lutAsset: String = "luts/leica.cube"
}
