package com.rrrcamera.app.data.model

import com.rrrcamera.app.core.tuning.IspTuningConstants

/**
 * OFF/ON are a plain manual toggle (unchanged behavior from before Step 37).
 * AUTO decides per-shot via CaptureAutoHdrUseCase's classical luma-histogram
 * heuristic (HdrSceneHeuristic) — see that use case's doc comment for why
 * it's a "shoot once, check, maybe redo as a bracket" design rather than a
 * live pre-shutter prediction.
 */
enum class HdrMode { OFF, ON, AUTO }

/**
 * Every field defaults to the same constant this app already used before
 * settings persistence existed (IspTuningConstants, or the literal defaults
 * CameraConfig/CameraViewModel used) — so a fresh install behaves exactly
 * like the app did pre-Step-36, not some different "new" default.
 */
data class AppSettings(
    val jpegQuality: Int = IspTuningConstants.JPEG_QUALITY,
    val stabilizationEnabled: Boolean = IspTuningConstants.VIDEO_STABILIZATION_ENABLED,
    val videoQuality: VideoQuality = VideoQuality.FHD,
    val videoFps: Int = IspTuningConstants.AE_TARGET_FPS,
    val hdrMode: HdrMode = HdrMode.OFF,
    /** Persisted but currently inert — no RAW capture pipeline exists yet, see RawSetting.kt. */
    val rawEnabled: Boolean = false,
    val timerSeconds: Int = 0,
    val gridEnabled: Boolean = false,
    /** Write GPS into photos (image-quality plan Q3.3). Off until the user turns it on and grants location. */
    val saveLocation: Boolean = false
)
