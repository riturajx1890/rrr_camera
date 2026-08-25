package com.rrrcamera.app.profiles

import com.rrrcamera.app.profiles.animeblue.AnimeBlueProfile
import com.rrrcamera.app.profiles.darkmacro.DarkMacroProfile
import com.rrrcamera.app.profiles.hasselblad.HasselbladProfile
import com.rrrcamera.app.profiles.inkpainting.InkPaintingProfile
import com.rrrcamera.app.profiles.jpnstyle.JpnStyleProfile
import com.rrrcamera.app.profiles.kodakgold.KodakGoldProfile
import com.rrrcamera.app.profiles.leica.LeicaProfile
import com.rrrcamera.app.profiles.main.MainProfile
import com.rrrcamera.app.profiles.pink.PinkProfile
import com.rrrcamera.app.profiles.retrofilm.RetroFilmProfile
import com.rrrcamera.app.profiles.sunset.SunsetProfile
import com.rrrcamera.app.profiles.zeiss.ZeissProfile

/** All 12 filters registered — Main/ZEISS/Kodak Gold free, the rest premium. */
object FilterRegistry {
    val all: List<BaseFilter> = listOf(
        MainProfile,
        ZeissProfile,
        KodakGoldProfile,
        LeicaProfile,
        HasselbladProfile,
        InkPaintingProfile,
        DarkMacroProfile,
        AnimeBlueProfile,
        SunsetProfile,
        PinkProfile,
        RetroFilmProfile,
        JpnStyleProfile
    )
    val free: List<BaseFilter> get() = all.filter { !it.isPremium }
    val premium: List<BaseFilter> get() = all.filter { it.isPremium }
}
