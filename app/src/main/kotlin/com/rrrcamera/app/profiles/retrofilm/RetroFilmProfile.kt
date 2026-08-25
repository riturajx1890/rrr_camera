package com.rrrcamera.app.profiles.retrofilm

import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.core.tuning.FilterTuningConstants
import com.rrrcamera.app.profiles.BaseFilter

/** AGC p10 — contrastBlack=1.95, vignette 0.13->1.9 (real, rendered), desaturated. */
object RetroFilmProfile : BaseFilter {
    override val id: String = "retro_film"
    override val name: String = "Retro Film"
    override val isPremium: Boolean = true
    override val profile: FilterProfile = FilterTuningConstants.RETRO_FILM
    override val lutAsset: String = "luts/retro_film.cube"
}
