package com.rrrcamera.app.camera

import android.hardware.camera2.CaptureRequest
import android.util.Range
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import com.rrrcamera.app.core.tuning.IspTuningConstants

/**
 * Applies only the tuning-XML values that have a real, standard Camera2
 * CaptureRequest equivalent: JPEG quality, AE target fps, video
 * stabilization, and quality-biased noise/edge processing on the still
 * capture (not on Preview — HIGH_QUALITY noise/edge modes are only
 * guaranteed fast enough for a single still shot, not a live repeating
 * feed, so Preview is left on the platform default to avoid stutter).
 *
 * pref_awb_key=20 and the cw/d50/d65/d75 rg-bg pairs from the XML are NOT
 * applied here: AWB "mode 20" is a Google Camera-internal algorithm index,
 * not a valid CaptureRequest.CONTROL_AWB_MODE value (which tops out around
 * 9), and the rg/bg pairs are AWB calibration chromaticity points used by
 * an algorithm to interpolate color temperature — not gains you feed
 * directly into COLOR_CORRECTION_GAINS. Faking either mapping here would
 * risk visibly wrong color. That part of the "look" (contrast, saturation,
 * hue, LUTs) is realized as an actual post-process pass in
 * GpuFilterRenderer.kt (Phase 4) instead of a CaptureRequest override.
 */
object IspTuning {

    fun applyToPreview(builder: Preview.Builder) {
        val interop = Camera2Interop.Extender(builder)
        interop.setCaptureRequestOption(
            CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
            Range(IspTuningConstants.AE_TARGET_FPS, IspTuningConstants.AE_TARGET_FPS)
        )
        if (IspTuningConstants.VIDEO_STABILIZATION_ENABLED) {
            interop.setCaptureRequestOption(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
            )
        }
    }

    fun applyToImageCapture(builder: ImageCapture.Builder) {
        builder.setJpegQuality(IspTuningConstants.JPEG_QUALITY)
        val interop = Camera2Interop.Extender(builder)
        interop.setCaptureRequestOption(
            CaptureRequest.NOISE_REDUCTION_MODE,
            CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
        )
        interop.setCaptureRequestOption(
            CaptureRequest.EDGE_MODE,
            CaptureRequest.EDGE_MODE_HIGH_QUALITY
        )
    }
}
