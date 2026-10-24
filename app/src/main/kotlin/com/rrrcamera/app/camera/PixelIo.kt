package com.rrrcamera.app.camera

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.os.Build
import java.nio.ByteOrder
import java.nio.IntBuffer

/**
 * Pixel access for the photo pipeline that keeps the photo's own colour
 * space (image-quality plan Q2.2).
 *
 * Bitmap.getPixels/setPixels convert to and from sRGB on API 26+, and
 * Bitmap.createBitmap(w, h, config) makes an sRGB bitmap — so every
 * processed shot (filter, HDR, Night, Portrait) was squeezed into sRGB and
 * saved without the camera's wide-gamut profile, even though the decode had
 * kept it. Here the pixels are copied raw (no conversion), processed in the
 * photo's own space, and written into a bitmap of that same space, which
 * Bitmap.compress then tags with the matching ICC profile.
 *
 * ML model inputs still use getPixels on purpose: the models expect sRGB.
 */

/** The colour space a processed result must be written back into. Opaque so callers need no API-26 types. */
class PixelSpace internal constructor(internal val colorSpace: Any?)

fun Bitmap.pixelSpace(): PixelSpace =
    PixelSpace(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) colorSpace else null)

/** Packed ARGB in this bitmap's own colour space. */
fun Bitmap.readArgb(): IntArray {
    val pixels = IntArray(width * height)
    if (config != Bitmap.Config.ARGB_8888) {
        getPixels(pixels, 0, width, 0, 0, width, height) // only ARGB_8888 has the raw layout below
        return pixels
    }
    copyPixelsToBuffer(IntBuffer.wrap(pixels))
    for (i in pixels.indices) pixels[i] = memoryToArgb(pixels[i])
    return pixels
}

/** A new ARGB_8888 bitmap in [space], holding [pixels] (packed ARGB, already in that space). [pixels] is reused as scratch. */
fun createArgbBitmap(pixels: IntArray, width: Int, height: Int, space: PixelSpace): Bitmap {
    val colorSpace = space.colorSpace
    val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && colorSpace is ColorSpace) {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, true, colorSpace)
    } else {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    }
    for (i in pixels.indices) pixels[i] = argbToMemory(pixels[i])
    bitmap.copyPixelsFromBuffer(IntBuffer.wrap(pixels))
    return bitmap
}

private val littleEndian = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN

// ARGB_8888 is stored as bytes R, G, B, A. Read as a native int that is
// 0xAABBGGRR on little-endian (every Android CPU), 0xRRGGBBAA on big-endian.
// Photos are opaque, so premultiplied = straight.
internal fun memoryToArgb(v: Int): Int =
    if (littleEndian) (v and 0xFF00FF00.toInt()) or ((v and 0xFF) shl 16) or ((v ushr 16) and 0xFF)
    else (v ushr 8) or (v shl 24)

internal fun argbToMemory(argb: Int): Int =
    if (littleEndian) (argb and 0xFF00FF00.toInt()) or ((argb and 0xFF) shl 16) or ((argb ushr 16) and 0xFF)
    else (argb shl 8) or (argb ushr 24)
