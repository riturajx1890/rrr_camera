package com.rrrcamera.app.profiles

import com.rrrcamera.app.core.tuning.FilterProfile

interface BaseFilter {
    val id: String
    val name: String
    val isPremium: Boolean
    val profile: FilterProfile
    val lutAsset: String
}
