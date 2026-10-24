package com.rrrcamera.app.data.model

import android.graphics.SurfaceTexture
import com.rrrcamera.app.camera.LensDetector
import com.rrrcamera.app.camera.PhysicalLens
import com.rrrcamera.app.core.tuning.IspTuningConstants
import java.util.concurrent.atomic.AtomicLong

/**
 * The three kinds of camera state that CameraConfig used to mix (design doc
 * 01 §4.2, problem A3). Writing what the open session reported back into the
 * same flow that decided reopens is what reopened the camera twice at cold
 * start: the first open wrote activeCameraId, which re-keyed the reopen.
 */

/** What the user asked for — written by intents and settings only. The only input to [sessionConfigFor]. */
data class CameraIntent(
    val lens: Lens = Lens.MAIN,
    val mode: CaptureMode = CaptureMode.PHOTO,
    val zoomRatio: Float = 1.0f,
    val flashMode: FlashMode = FlashMode.OFF,
    val exposureCompensation: Int = 0,
    val videoQuality: VideoQuality = VideoQuality.FHD,
    val videoFps: Int = IspTuningConstants.AE_TARGET_FPS,
    val stabilizationEnabled: Boolean = IspTuningConstants.VIDEO_STABILIZATION_ENABLED,
    val jpegQuality: Int = IspTuningConstants.JPEG_QUALITY
)

/** Reported by the open session — read-only to everything above the repository. */
data class SessionInfo(
    val cameraId: String,
    val isFront: Boolean,
    val sensorOrientation: Int,
    val previewWidth: Int,
    val previewHeight: Int,
    val exposureMin: Int,
    val exposureMax: Int,
    val exposureStep: Float,
    val zoomMinRatio: Float,
    val zoomMaxRatio: Float,
    val availableZoomRatios: List<Float>,
    /** Vendor extensions this camera offers (Camera2 extensions: "NIGHT", "HDR", …) — image-quality plan U-Ext.1. */
    val extensions: List<String> = emptyList(),
    /** Manual focus is offered only when the lens supports it (image-quality plan U-Frag.1). */
    val supportsManualFocus: Boolean = false
)

/** The session shapes CameraEngine builds: only Video differs (16:9 preview, fps range, stabilisation). */
enum class SessionTemplate { PHOTO, VIDEO }

/**
 * Everything that needs a new capture session. The camera reopens when, and
 * only when, this changes or the preview surface is replaced ([SurfaceToken]).
 * Everything else — zoom within one lens, EV, flash, AF/AE lock, JPEG
 * quality, and video quality (read when recording starts) — is applied to
 * the open session.
 *
 * The preview size isn't here: CameraEngine picks it from the template and
 * the surface, and a new surface size always comes with a new SurfaceToken.
 */
data class SessionConfig(
    val cameraId: String,
    val template: SessionTemplate,
    /** Baked into the Video preview request; null in Photo, where it's irrelevant. */
    val videoFps: Int?,
    val stabilizationEnabled: Boolean?
)

/**
 * Pure: [intent] → the session it needs. The back camera is the physical
 * lens the zoom ratio falls on — the same lens ZoomMath.plan targets — so a
 * lens crossing changes cameraId and nothing else does.
 */
fun sessionConfigFor(intent: CameraIntent, backLenses: List<PhysicalLens>, frontCameraId: String?): SessionConfig {
    val cameraId = if (intent.lens == Lens.FRONT) {
        frontCameraId ?: "1"
    } else {
        LensDetector.bestLensFor(intent.zoomRatio, backLenses)?.cameraId ?: "0"
    }
    val isVideo = intent.mode == CaptureMode.VIDEO
    return SessionConfig(
        cameraId = cameraId,
        template = if (isVideo) SessionTemplate.VIDEO else SessionTemplate.PHOTO,
        videoFps = if (isVideo) intent.videoFps else null,
        stabilizationEnabled = if (isVideo) intent.stabilizationEnabled else null
    )
}

/**
 * One preview surface instance (design doc 02 §3.6). Compared by identity,
 * not value: a new SurfaceTexture of the same size still needs a new session,
 * because the old session's output is gone.
 */
class SurfaceToken(val surfaceTexture: SurfaceTexture, val width: Int, val height: Int) {
    val id: Long = nextId.incrementAndGet()

    override fun toString() = "SurfaceToken#$id(${width}x$height)"

    private companion object {
        val nextId = AtomicLong()
    }
}
