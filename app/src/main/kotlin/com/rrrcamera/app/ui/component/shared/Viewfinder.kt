package com.rrrcamera.app.ui.component.shared

import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrrcamera.app.data.model.Lens
import com.rrrcamera.app.viewmodel.CameraViewModel

@Composable
fun Viewfinder(
    cameraViewModel: CameraViewModel,
    modifier: Modifier = Modifier,
    onFocusTap: (Offset) -> Unit = {},
    onFocusLongPress: (Offset) -> Unit = {}
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val config by cameraViewModel.config.collectAsStateWithLifecycle()

    var surfaceTexture by remember { mutableStateOf<SurfaceTexture?>(null) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    // Bumped on ON_RESUME to force the camera-(re)open LaunchedEffect below
    // to re-run even though none of its other keys changed — raw Camera2 has
    // no CameraX-style automatic lifecycle binding, so pause/resume across a
    // backgrounding is now this composable's own responsibility.
    var resumeTrigger by remember { mutableIntStateOf(0) }

    val textureView = remember {
        TextureView(context).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                    surfaceTexture = st
                    viewSize = IntSize(width, height)
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                    viewSize = IntSize(width, height)
                }

                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    surfaceTexture = null
                    return true
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
            }
        }
    }

    // Re-keyed on everything CameraEngine.open needs: which physical camera
    // (lens/activeCameraId), mode (different session shape for video), video
    // quality/fps/stabilization (baked into the session at open time), and
    // jpegQuality (still capture-time knob, but also worth an open() refresh
    // for a settings-value round-trip guarantee — cheap since it's the same
    // path).
    LaunchedEffect(
        lifecycleOwner,
        surfaceTexture,
        resumeTrigger,
        config.lens,
        config.mode,
        config.videoQuality,
        config.videoFps,
        config.stabilizationEnabled,
        config.jpegQuality,
        config.activeCameraId
    ) {
        val texture = surfaceTexture ?: return@LaunchedEffect
        if (viewSize.width == 0 || viewSize.height == 0) return@LaunchedEffect
        cameraViewModel.startCamera(texture, viewSize.width, viewSize.height)
    }

    LaunchedEffect(viewSize, config.sensorOrientation, config.previewBufferWidth, config.previewBufferHeight, config.lens) {
        if (viewSize.width == 0 || viewSize.height == 0) return@LaunchedEffect
        textureView.setTransform(
            computePreviewTransform(
                viewWidth = viewSize.width,
                viewHeight = viewSize.height,
                bufferWidth = config.previewBufferWidth,
                bufferHeight = config.previewBufferHeight,
                rotationDegrees = config.sensorOrientation,
                mirror = config.lens == Lens.FRONT
            )
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> cameraViewModel.pauseCamera()
                Lifecycle.Event.ON_RESUME -> resumeTrigger++
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            cameraViewModel.pauseCamera()
        }
    }

    // Read inside the gesture coroutines via rememberUpdatedState rather than
    // as a pointerInput key — restarting the gesture detector on every zoom
    // tick (from our own setZoomRatio calls) would drop mid-pinch pointer
    // tracking.
    val latestConfig by rememberUpdatedState(config)

    AndroidView(
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { offset ->
                        val nx = (offset.x / size.width).coerceIn(0f, 1f)
                        val ny = (offset.y / size.height).coerceIn(0f, 1f)
                        cameraViewModel.focusAt(nx, ny)
                        onFocusTap(offset)
                    },
                    onLongPress = { offset ->
                        val nx = (offset.x / size.width).coerceIn(0f, 1f)
                        val ny = (offset.y / size.height).coerceIn(0f, 1f)
                        cameraViewModel.lockFocusAt(nx, ny)
                        onFocusLongPress(offset)
                    }
                )
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, _, zoom, _ ->
                    // Single-finger taps/drags leave zoom at 1f (no scale
                    // component), so this only fires for genuine pinches —
                    // it can't fight with the tap detector above.
                    if (zoom == 1f) return@detectTransformGestures
                    val cfg = latestConfig
                    val newRatio = (cfg.zoomRatio * zoom).coerceIn(cfg.zoomMinRatio, cfg.zoomMaxRatio)
                    cameraViewModel.setZoomRatio(newRatio)
                }
            },
        factory = { textureView }
    )
}

/**
 * TextureView draws its SurfaceTexture buffer stretched to exactly fill the
 * view's own bounds by default, ignoring both the buffer's real aspect ratio
 * and its sensor-mounted rotation. Structurally this follows Google's
 * Camera2Basic sample (rect-remap → aspect-fill scale → rotate last), kept
 * because — unlike sizing/rotating the AndroidView itself via graphicsLayer —
 * transforming the buffer *content* inside a TextureView whose own layout
 * bounds never change means anything outside those bounds is auto-clipped by
 * the normal View canvas, so this can never bleed into sibling composables
 * (the zoom bar, mode bar, etc.) the way an oversized rotated AndroidView can.
 *
 * The rotation sign here is the part that's been genuinely hard to pin down
 * without a live device: SENSOR_ORIENTATION is documented as "clockwise
 * degrees to rotate for an upright image" and that exact value already
 * produces correct JPEG captures via CaptureRequest.JPEG_ORIENTATION, but
 * TextureView.setTransform's matrix has historically proven easy to get
 * backwards for exactly this reason (its src/dst rect ordering doesn't behave
 * like a plain Canvas.drawBitmap matrix) — a positive postRotate(90) did not
 * produce a correctly-oriented preview on-device, so this now rotates the
 * opposite direction instead.
 */
internal fun computePreviewTransform(
    viewWidth: Int,
    viewHeight: Int,
    bufferWidth: Int,
    bufferHeight: Int,
    rotationDegrees: Int,
    mirror: Boolean
): Matrix {
    val matrix = Matrix()
    if (viewWidth <= 0 || viewHeight <= 0 || bufferWidth <= 0 || bufferHeight <= 0) return matrix

    val viewRect = RectF(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
    val centerX = viewRect.centerX()
    val centerY = viewRect.centerY()

    when (rotationDegrees) {
        // On-device A/B established the sign empirically: postRotate(+90)
        // came out 90° left, postRotate(-90) came out 90° right — bisecting
        // those two symmetric, opposite-direction errors puts the correct
        // answer at 0° extra rotation. The setRectToRect(viewRect,
        // bufferRectSwapped, FILL) step above already reorients the content
        // by itself (its independent-per-axis scale factors, computed
        // against the deliberately width/height-swapped bufferRect, bake in
        // the needed 90° correction), so any further postRotate call was
        // double-applying it.
        90 -> {
            val bufferRect = RectF(0f, 0f, bufferHeight.toFloat(), bufferWidth.toFloat())
            bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
            matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
            val scale = maxOf(viewHeight.toFloat() / bufferHeight, viewWidth.toFloat() / bufferWidth)
            matrix.postScale(scale, scale, centerX, centerY)
        }
        // The opposite physical sensor mounting — same swap/scale, but
        // needs the full 180° flip on top since it's the mirror-image case
        // of the 90° mounting handled above (untested on-device; extending
        // the confirmed-correct 90° case by symmetry until a device that
        // actually reports 270° surfaces).
        270 -> {
            val bufferRect = RectF(0f, 0f, bufferHeight.toFloat(), bufferWidth.toFloat())
            bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
            matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
            val scale = maxOf(viewHeight.toFloat() / bufferHeight, viewWidth.toFloat() / bufferWidth)
            matrix.postScale(scale, scale, centerX, centerY)
            matrix.postRotate(180f, centerX, centerY)
        }
        180 -> matrix.postRotate(180f, centerX, centerY)
    }

    if (mirror) matrix.postScale(-1f, 1f, centerX, centerY)
    return matrix
}
