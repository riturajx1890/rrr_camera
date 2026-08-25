package com.rrrcamera.app.core.tuning

/**
 * Individual Typology Angle (ITA°) skin-tone classification thresholds — a
 * standard, published dermatological/colorimetric scale (Chardon, Cretois
 * & Hourseau, 1991), widely used in skin-tone research including work on
 * camera fairness across skin tones. Not app-specific or fabricated data —
 * these are the same published threshold values used across that
 * literature.
 *
 * ITA° = arctan((L* - 50) / b*) * (180/pi), computed from CIELAB values —
 * see SkinToneCorrection.kt for the RGB -> XYZ -> Lab -> ITA° pipeline.
 */
object SkinToneConstants {
    const val ITA_VERY_LIGHT = 55f
    const val ITA_LIGHT = 41f
    const val ITA_INTERMEDIATE = 28f
    const val ITA_TAN = 10f
    const val ITA_BROWN = -30f
    // Below ITA_BROWN = Dark.

    // sRGB (D65) -> CIEXYZ, standard matrix coefficients.
    const val XYZ_R_X = 0.4124564f
    const val XYZ_G_X = 0.3575761f
    const val XYZ_B_X = 0.1804375f
    const val XYZ_R_Y = 0.2126729f
    const val XYZ_G_Y = 0.7151522f
    const val XYZ_B_Y = 0.0721750f
    const val XYZ_R_Z = 0.0193339f
    const val XYZ_G_Z = 0.1191920f
    const val XYZ_B_Z = 0.9503041f

    // CIE D65 standard illuminant reference white (2-degree observer).
    const val D65_WHITE_X = 0.95047f
    const val D65_WHITE_Y = 1.0f
    const val D65_WHITE_Z = 1.08883f

    // Classical (non-ML) YCbCr skin-chrominance range — commonly cited
    // approximate bounds from skin-detection literature (Chai & Ngan-style
    // rules), not calibrated against a dataset of this app's own captures
    // (it doesn't have one). Used only to decide which pixels *within* the
    // Step 26 person mask are plausibly skin vs. hair/clothing/background
    // bleed — never a substitute for the segmentation mask itself.
    const val SKIN_CB_MIN = 77f
    const val SKIN_CB_MAX = 127f
    const val SKIN_CR_MIN = 133f
    const val SKIN_CR_MAX = 173f
}
