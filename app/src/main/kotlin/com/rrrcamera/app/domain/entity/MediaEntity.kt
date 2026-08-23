package com.rrrcamera.app.domain.entity

enum class MediaType { PHOTO, VIDEO }

/** Pure-Kotlin counterpart to data/model/MediaItem.kt — no Android framework types. */
data class MediaEntity(
    val id: String,
    val uriString: String,
    val displayName: String,
    val dateTakenMillis: Long,
    val type: MediaType,
    val widthPx: Int,
    val heightPx: Int,
    val durationMillis: Long = 0L
)
