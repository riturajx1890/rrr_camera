package com.rrrcamera.app.core.tuning

/**
 * Condensed from LM_CCD_NFS.agc (6258 params across 12 profiles, 170 param
 * types each — see configs/RRR_Camera_AGC_Filter_Reference.txt for the full
 * per-profile listing). Only the values FilterRenderer.kt actually
 * consumes (a color matrix, a tone curve, and a vignette) are kept here —
 * saturation, contrast_black, brightness, tone_custom, and vignette
 * start/end where the source profile defines one. Per-channel hue shifts
 * and the rest of each profile's 170 params are not reproduced; if a
 * specific filter's look needs finer color-matrix control later, extend
 * FilterProfile then rather than front-loading fields nothing reads yet.
 */
data class FilterProfile(
    val saturation: Float = 1.0f,
    val contrastBlack: Float = 1.0f,
    val brightness: Float = 0f,
    val vignetteStart: Float? = null,
    val vignetteEnd: Float? = null,
    // Real AGC tone_custom curve: 5 output values for input x = 0, 0.25,
    // 0.5, 0.75, 1.0. contrast_black (1.45-2.50 across these profiles) is
    // NOT applied as a literal linear gain — at these magnitudes that hard-
    // clips a big chunk of the tonal range independently per R/G/B channel,
    // producing blotches of unrelated hues wherever a pixel's channels sit
    // at different distances from the clip point. tone_custom is the real
    // transfer curve those contrast_black values actually drive in Google
    // Camera's own rendering — a smooth curve spanning the full [0,1] range
    // with no hard clipping. Null only for Main, which has no tone_custom
    // in the AGC reference (see ColorMatrix.toneCurvePoints for its
    // fallback).
    val toneCurve: List<Float>? = null
)

object FilterTuningConstants {
    val MAIN = FilterProfile(saturation = 1.0f, contrastBlack = 0.85f)
    val ZEISS = FilterProfile(
        saturation = 1.05f,
        contrastBlack = 1.90f,
        toneCurve = listOf(0.00f, 0.17f, 0.50f, 0.81f, 1.00f)
    )
    val INK_PAINTING = FilterProfile(
        saturation = 1.0f,
        contrastBlack = 1.90f,
        brightness = -0.3f,
        toneCurve = listOf(0.00f, 0.13f, 0.42f, 0.75f, 1.00f)
    )
    val DARK_MACRO = FilterProfile(
        saturation = 1.13f,
        brightness = 0.093f,
        vignetteStart = 0.3f,
        vignetteEnd = 1.19f,
        toneCurve = listOf(0.00f, 0.25f, 0.61f, 0.84f, 1.00f)
    )
    val LEICA = FilterProfile(
        saturation = 1.19f,
        contrastBlack = 1.45f,
        toneCurve = listOf(0.00f, 0.21f, 0.51f, 0.82f, 1.00f)
    )
    val ANIME_BLUE = FilterProfile(
        saturation = 1.19f,
        contrastBlack = 1.90f,
        brightness = -0.39f,
        toneCurve = listOf(0.00f, 0.21f, 0.51f, 0.82f, 1.00f)
    )
    val HASSELBLAD = FilterProfile(
        saturation = 1.13f,
        contrastBlack = 1.90f,
        toneCurve = listOf(0.00f, 0.16f, 0.41f, 0.74f, 1.00f)
    )
    val SUNSET = FilterProfile(
        saturation = 1.0f,
        contrastBlack = 2.50f,
        brightness = 0.11f,
        toneCurve = listOf(0.00f, 0.16f, 0.43f, 0.76f, 1.00f)
    )
    val PINK = FilterProfile(
        saturation = 1.05f,
        contrastBlack = 1.90f,
        toneCurve = listOf(0.00f, 0.24f, 0.58f, 0.84f, 1.00f)
    )
    val KODAK_GOLD = FilterProfile(
        saturation = 1.19f,
        contrastBlack = 2.20f,
        toneCurve = listOf(0.00f, 0.24f, 0.59f, 0.84f, 1.00f)
    )
    // Retro Film's last control point (1.00 -> 0.96) is real sourced data,
    // not a bug — highlights never quite reach full white, giving the
    // faded/washed-out look the filter is going for.
    val RETRO_FILM = FilterProfile(
        contrastBlack = 1.95f,
        vignetteStart = 0.13f,
        vignetteEnd = 1.9f,
        toneCurve = listOf(0.00f, 0.18f, 0.55f, 0.82f, 0.96f)
    )
    val JPN_STYLE = FilterProfile(
        saturation = 1.19f,
        contrastBlack = 1.70f,
        brightness = 0.10f,
        toneCurve = listOf(0.00f, 0.26f, 0.60f, 0.85f, 1.00f)
    )
}
