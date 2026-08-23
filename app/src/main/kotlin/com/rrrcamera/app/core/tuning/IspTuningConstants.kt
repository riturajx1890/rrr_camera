package com.rrrcamera.app.core.tuning

/**
 * Condensed from Rudra_LMC_R15_v4.xml (2903 params — see
 * configs/RRR_Camera_XML_Tuning_Reference.txt for the full listing).
 * Illuminant WB gains are shared across all lens IDs in the source XML
 * (identical for _2/_3/_4/_5/main), so they are not duplicated per lens here.
 */
object IspTuningConstants {

    // AWB mode per lens (pref_awb_key / _main / _front)
    const val AWB_MODE_BACK = 20
    const val AWB_MODE_MAIN = 16
    const val AWB_MODE_FRONT = 12

    const val SATURATION_CCT = 1.0

    /** Illuminant white-balance gain pair (red/green, blue/green). */
    data class WbGain(val redGain: Double, val blueGain: Double)

    val WB_GAIN_CW = WbGain(redGain = 0.5925, blueGain = 0.38687)
    val WB_GAIN_D50 = WbGain(redGain = 0.56849, blueGain = 0.52432)
    val WB_GAIN_D65 = WbGain(redGain = 0.48314, blueGain = 0.62205)
    val WB_GAIN_D75 = WbGain(redGain = 0.44877, blueGain = 0.6526)
    val WB_GAIN_A = WbGain(redGain = 0.87653, blueGain = 0.33315)
    val WB_GAIN_F = WbGain(redGain = 0.63122, blueGain = 0.39831)
    val WB_GAIN_H = WbGain(redGain = 1.07277, blueGain = 0.27259)
    val WB_GAIN_TL84 = WbGain(redGain = 0.66994, blueGain = 0.40975)

    const val JPEG_QUALITY = 97
    const val BLACK_LEVEL = 3

    const val ISO_NOISE_COEFF = 0.5

    const val VIDEO_STABILIZATION_ENABLED = true
    const val VIDEO_FPS_4K = 60
    const val VIDEO_FPS_NORMAL = 60
    const val MAX_ZOOM_30FPS = 8.0
    const val AE_TARGET_FPS = 30

    /**
     * Raw hex-encoded fields from the XML (little-endian IEEE-754 bytes,
     * confirmed by decoding a known default value elsewhere in the same file
     * — see HexDecoderTest). Kept as raw hex rather than a pre-decoded
     * constant here because these specific fields haven't been validated
     * against a real capture yet; decode and sanity-check them against an
     * actual photo when they're wired into IspTuning.kt (Step 04) before
     * trusting the numeric result.
     */
    const val SHARPNESS_GAIN_HEX = "08F2B752"
    const val SOFT_SHARP_HEX = "04906B1E"
    const val LUMA_A_HEX = "20F5036F"
    const val SATURATION_LDR_HEX = "07D02D1E"
}
