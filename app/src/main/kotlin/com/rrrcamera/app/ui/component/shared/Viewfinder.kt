package com.rrrcamera.app.ui.component.shared

import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrrcamera.app.camera.FilterPreview
import com.rrrcamera.app.core.tuning.FilterProfile
import com.rrrcamera.app.data.model.SurfaceToken
import com.rrrcamera.app.data.model.Lens
import com.rrrcamera.app.viewmodel.CameraViewModel

@Composable
fun Viewfinder(
    cameraViewModel: CameraViewModel,
    modifier: Modifier = Modifier,
    /** The filter to preview live (null = none, e.g. Video, which doesn't record filters). */
    previewFilter: FilterProfile? = null,
    onFocusTap: (Offset) -> Unit = {},
    onFocusLongPress: (Offset) -> Unit = {}
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val config by cameraViewModel.config.collectAsStateWithLifecycle()

    var viewSize by remember { mutableStateOf(IntSize.Zero) }

    // This view only reports facts — the surface and whether the screen is
    // visible; CameraSessionController decides when to open and close
    // (design doc 02). One token per SurfaceTexture instance (§3.6): a size
    // change keeps the token, so Video's 16:9 resize right after the mode
    // change doesn't open the camera a second time.
    val textureView = remember {
        TextureView(context).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                    viewSize = IntSize(width, height)
                    cameraViewModel.setPreviewSurface(SurfaceToken(st, width, height))
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                    viewSize = IntSize(width, height)
                }

                // false = the controller releases it, not the TextureView: only
                // after the camera session that draws into it has closed (§3.6).
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    cameraViewModel.setPreviewSurface(null)
                    return false
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
            }
        }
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

    // Visible means started, not resumed (doc 02 §3.4): in split screen the
    // app that isn't focused is paused but still on screen, and keeps its preview.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> cameraViewModel.setCameraVisible(true)
                Lifecycle.Event.ON_STOP -> cameraViewModel.setCameraVisible(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            cameraViewModel.setCameraVisible(false)
        }
    }

    // Read inside the gesture coroutines via rememberUpdatedState rather than
    // as a pointerInput key — restarting the gesture detector on every zoom
    // tick (from our own setZoomRatio calls) would drop mid-pinch pointer
    // tracking.
    val latestConfig by rememberUpdatedState(config)

    // Live filter preview (FilterPreview): a colour matrix on the TextureView's
    // layer paint, so the GPU recolours the preview at no per-pixel cost.
    LaunchedEffect(previewFilter) {
        val matrix = previewFilter?.let { FilterPreview.colorMatrix(it) }?.takeUnless { FilterPreview.isIdentity(it) }
        textureView.setLayerPaint(matrix?.let { Paint().apply { colorFilter = ColorMatrixColorFilter(it) } })
    }
    val vignette = previewFilter?.vignetteStart?.let { start -> start to (previewFilter.vignetteEnd ?: start) }

    AndroidView(
        modifier = modifier
            .drawWithContent {
                drawContent()
                // Same falloff as FilterRenderer: up to 40 % darker, smoothstep
                // over the normalized distance from the centre.
                if (vignette != null) {
                    scale(scaleX = size.width, scaleY = size.height, pivot = Offset.Zero) {
                        val stops = (0..8).map { k ->
                            val d = k / 8f * 0.75f
                            val t = ((d - vignette.first) / (vignette.second - vignette.first)).coerceIn(0f, 1f)
                            (d / 0.75f) to Color.Black.copy(alpha = 0.4f * t * t * (3f - 2f * t))
                        }.toTypedArray()
                        drawRect(
                            brush = Brush.radialGradient(*stops, center = Offset(0.5f, 0.5f), radius = 0.75f),
                            size = Size(1f, 1f)
                        )
                    }
                }
            }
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
 * SENSOR_ORIENTATION is still needed for JPEG captures
 * (CaptureRequest.JPEG_ORIENTATION), but not as a preview rotation — see
 * [extraPreviewRotation].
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

    // Undo TextureView's stretch (rect-remap to the content's true size),
    // then scale uniformly until the content covers the view (center-crop).
    val sideways = isSidewaysSensor(rotationDegrees)
    val contentWidth = if (sideways) bufferHeight else bufferWidth
    val contentHeight = if (sideways) bufferWidth else bufferHeight
    val bufferRect = RectF(0f, 0f, contentWidth.toFloat(), contentHeight.toFloat())
    bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
    matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
    val scale = previewFillScale(viewWidth, viewHeight, bufferWidth, bufferHeight, sideways)
    matrix.postScale(scale, scale, centerX, centerY)

    val extraRotation = extraPreviewRotation(rotationDegrees)
    if (extraRotation != 0f) matrix.postRotate(extraRotation, centerX, centerY)

    if (mirror) matrix.postScale(-1f, 1f, centerX, centerY)
    return matrix
}

/**
 * Uniform scale that makes the (already un-stretched) preview content cover
 * a [viewWidth]x[viewHeight] view, cropping whatever overflows. In this
 * portrait-locked UI a [sideways] sensor's landscape buffer is shown turned
 * upright, so its width pairs with the view's height.
 *
 * Bug this fixes: the formula was copied from Camera2Basic's LANDSCAPE
 * branch (view height ÷ buffer height), which in portrait is off by the
 * buffer's aspect — every preview was cropped 1.33× (a 4:3 view showed only
 * 75% of the field of view in each direction), so all modes looked zoomed in.
 */
internal fun previewFillScale(viewWidth: Int, viewHeight: Int, bufferWidth: Int, bufferHeight: Int, sideways: Boolean): Float {
    if (viewWidth <= 0 || viewHeight <= 0 || bufferWidth <= 0 || bufferHeight <= 0) return 1f
    val contentWidth = if (sideways) bufferHeight else bufferWidth
    val contentHeight = if (sideways) bufferWidth else bufferHeight
    return maxOf(viewWidth.toFloat() / contentWidth, viewHeight.toFloat() / contentHeight)
}

/** 90° and 270° sensors deliver a landscape buffer into this portrait-locked view, so the rect-remap must use the buffer's swapped (height, width) shape. */
internal fun isSidewaysSensor(rotationDegrees: Int): Boolean = rotationDegrees == 90 || rotationDegrees == 270

/**
 * Rotation applied on top of the rect-remap, for a portrait-locked UI.
 *
 * The camera framework already applies SENSOR_ORIENTATION to the
 * SurfaceTexture's own buffer transform, so 90° and 270° sensors need no
 * extra rotation (on-device A/B on the 90° back camera: +90 came out 90° left,
 * -90 came out 90° right, so 0 is correct). This is also why Google's
 * Camera2Basic only rotates for display rotation, never sensor orientation.
 * A 270° sensor is not a "mirror image" of the 90° case needing a 180° flip;
 * that flip rendered typical front cameras (which report 270°) upside down.
 */
internal fun extraPreviewRotation(rotationDegrees: Int): Float = when (rotationDegrees) {
    180 -> 180f
    else -> 0f
}
