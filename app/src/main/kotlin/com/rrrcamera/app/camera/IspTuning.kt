package com.rrrcamera.app.camera

import android.hardware.camera2.CaptureRequest
import android.util.Log
import com.rrrcamera.app.data.model.FlashMode

private const val TAG = "IspTuning"

// A real vendor AWB extension index (confirmed present on some OEMs, e.g.
// Nothing Phone) — NOT a guess. Only ever set when the device's own
// CONTROL_AWB_AVAILABLE_MODES characteristic actually lists it (see
// CameraEngine.supportsVendorAwb), so this never forces an unadvertised enum
// value the HAL didn't say it supports.
private const val AWB_MODE_VENDOR = 20

/**
 * Builds real Camera2 CaptureRequest options — ported from the working,
 * device-tested Camera2 engine in the sibling Flutter project (same author,
 * same tuning values, verified on real hardware) rather than designed fresh.
 * Two entry points: [applyToPreview] for the repeating preview/video request,
 * [applyToCapture] for a still-JPEG TEMPLATE_STILL_CAPTURE request.
 */
object IspTuning {

    fun applyToPreview(
        builder: CaptureRequest.Builder,
        flashMode: FlashMode,
        isFrontCamera: Boolean,
        supportsVendorAwb: Boolean
    ) {
        applyCapturePipeline(builder, isFrontCamera, supportsVendorAwb)
        safe("AF-preview") {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        }
        applyOis(builder)
        applyAeFlashPreview(builder, flashMode)
    }

    /**
     * The video preview and the recording request (plan PLAN_VIDEO V3.3):
     * continuous-video AF, which refocuses smoothly instead of the photo
     * mode's snap-and-hunt, and the FAST noise-reduction and edge modes —
     * Camera2's HIGH_QUALITY modes may lower the frame rate, so a 30 fps
     * clip could stutter. OIS follows the stabilization setting.
     */
    fun applyToVideo(
        builder: CaptureRequest.Builder,
        flashMode: FlashMode,
        isFrontCamera: Boolean,
        supportsVendorAwb: Boolean,
        stabilizationEnabled: Boolean
    ) {
        applyCapturePipeline(builder, isFrontCamera, supportsVendorAwb, video = true)
        safe("AF-video") {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
        }
        safe("OIS-video") {
            builder.set(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                if (stabilizationEnabled) CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON else CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF
            )
        }
        applyAeFlashPreview(builder, flashMode)
    }

    fun applyToCapture(
        builder: CaptureRequest.Builder,
        flashMode: FlashMode,
        isFrontCamera: Boolean,
        supportsVendorAwb: Boolean,
        jpegQuality: Int
    ) {
        applyCapturePipeline(builder, isFrontCamera, supportsVendorAwb)
        safe("AF-capture") {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            builder.set(CaptureRequest.CONTROL_CAPTURE_INTENT, CaptureRequest.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)
        }
        applyOis(builder)
        applyAeFlashCapture(builder, flashMode)
        builder.set(CaptureRequest.JPEG_QUALITY, jpegQuality.toByte())
    }

    // ── Shared pipeline settings — applied to both preview and capture ──────
    private fun applyCapturePipeline(builder: CaptureRequest.Builder, isFrontCamera: Boolean, supportsVendorAwb: Boolean, video: Boolean = false) {
        safe("AWB") {
            val awbMode = if (isFrontCamera || !supportsVendorAwb) CaptureRequest.CONTROL_AWB_MODE_AUTO else AWB_MODE_VENDOR
            builder.set(CaptureRequest.CONTROL_AWB_MODE, awbMode)
        } fallback {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
        }
        val fast = isFrontCamera || video
        safe("EdgeMode") {
            builder.set(CaptureRequest.EDGE_MODE, if (fast) CaptureRequest.EDGE_MODE_FAST else CaptureRequest.EDGE_MODE_HIGH_QUALITY)
        }
        safe("NoiseReduction") {
            builder.set(
                CaptureRequest.NOISE_REDUCTION_MODE,
                if (fast) CaptureRequest.NOISE_REDUCTION_MODE_FAST else CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
            )
        }
        safe("ToneMap") { builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_HIGH_QUALITY) }
        safe("ShadingMode") { builder.set(CaptureRequest.SHADING_MODE, CaptureRequest.SHADING_MODE_HIGH_QUALITY) }
        safe("EffectMode") { builder.set(CaptureRequest.CONTROL_EFFECT_MODE, CaptureRequest.CONTROL_EFFECT_MODE_OFF) }
        safe("AwbLock") { builder.set(CaptureRequest.CONTROL_AWB_LOCK, false) }
    }

    private fun applyOis(builder: CaptureRequest.Builder) {
        safe("OIS") {
            builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
        }
    }

    private fun applyAeFlashPreview(builder: CaptureRequest.Builder, flashMode: FlashMode) {
        safe("AE-preview flash=$flashMode") {
            when (flashMode) {
                FlashMode.ON -> {
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                }
                FlashMode.OFF -> {
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
                FlashMode.AUTO -> {
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
                    builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
            }
        }
    }

    private fun applyAeFlashCapture(builder: CaptureRequest.Builder, flashMode: FlashMode) {
        safe("AE-capture flash=$flashMode") {
            when (flashMode) {
                FlashMode.ON -> {
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH)
                    builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_SINGLE)
                }
                FlashMode.OFF -> {
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
                FlashMode.AUTO -> {
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
                }
            }
        }
    }

    // ── Tiny DSL to swallow unsupported-key exceptions per device ───────────
    private fun safe(tag: String, block: () -> Unit): Fallback {
        return try {
            block()
            Fallback(null)
        } catch (e: Exception) {
            Log.d(TAG, "[$tag] not supported: ${e.message}")
            Fallback(e)
        }
    }

    private class Fallback(private val error: Exception?) {
        infix fun fallback(block: () -> Unit) {
            if (error != null) try { block() } catch (_: Exception) { }
        }
    }
}
