package com.rrrcamera.app.profiles.animeblue

import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.core.tuning.FilterTuningConstants
import com.rrrcamera.app.profiles.BaseFilter

/** AGC p5 — sat=1.19, contrastBlack=1.90, brightness=-0.39. Crushed shadows, vivid blue shift. */
object AnimeBlueProfile : BaseFilter {
    override val id: String = "anime_blue"
    override val name: String = "Anime Blue"
    override val isPremium: Boolean = true
    override val profile: FilterProfile = FilterTuningConstants.ANIME_BLUE
    override val lutAsset: String = "luts/anime_blue.cube"
}
