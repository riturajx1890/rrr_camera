package com.rrrcamera.app.profiles.inkpainting

import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.core.tuning.FilterTuningConstants
import com.rrrcamera.app.profiles.BaseFilter

/** AGC p2 — sat=1.0, contrastBlack=1.90, brightness=-0.30, near-B&W feel with strong edge contrast. */
object InkPaintingProfile : BaseFilter {
    override val id: String = "ink_painting"
    override val name: String = "Ink Painting"
    override val isPremium: Boolean = true
    override val profile: FilterProfile = FilterTuningConstants.INK_PAINTING
    override val lutAsset: String = "luts/ink_painting.cube"
}
