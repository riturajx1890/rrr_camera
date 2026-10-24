package com.rrrcamera.app.data.datasource

import androidx.exifinterface.media.ExifInterface

/**
 * Carries the camera's EXIF across a re-encode (design doc 03 §3.4,
 * image-quality plan Q2). Bitmap.compress writes no EXIF at all, so every
 * processed shot — filter, HDR, Night, Portrait — used to lose exposure,
 * ISO, lens and time data and keep only the orientation tag written back by
 * hand.
 *
 * Only tags that still describe the new file are copied: capture settings,
 * device, time and place. Size, thumbnail, colour-space and maker-note tags
 * are left out — they describe the original encoding, and the ICC profile
 * Bitmap.compress embeds is what carries the colour space now.
 */
internal object ExifCopy {

    private val TAGS = listOf(
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_LENS_MAKE,
        ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME,
        ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_APERTURE_VALUE,
        ExifInterface.TAG_SHUTTER_SPEED_VALUE,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        ExifInterface.TAG_EXPOSURE_PROGRAM,
        ExifInterface.TAG_EXPOSURE_MODE,
        ExifInterface.TAG_METERING_MODE,
        ExifInterface.TAG_BRIGHTNESS_VALUE,
        ExifInterface.TAG_FLASH,
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_LIGHT_SOURCE,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_DIGITAL_ZOOM_RATIO,
        ExifInterface.TAG_SCENE_CAPTURE_TYPE,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_PROCESSING_METHOD
    )

    fun read(exif: ExifInterface): Map<String, String> =
        TAGS.mapNotNull { tag -> exif.getAttribute(tag)?.let { tag to it } }.toMap()

    /** Writes [tags] plus [orientation] into [target] and saves it. */
    fun write(target: ExifInterface, tags: Map<String, String>, orientation: Int) {
        for ((tag, value) in tags) target.setAttribute(tag, value)
        target.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
        target.saveAttributes()
    }
}
