package com.rrrcamera.app.data.model

import android.net.Uri

sealed class MediaItem {
    abstract val uri: Uri
    abstract val displayName: String
    abstract val dateTakenMillis: Long

    data class Photo(
        override val uri: Uri,
        override val displayName: String,
        override val dateTakenMillis: Long,
        val widthPx: Int,
        val heightPx: Int
    ) : MediaItem()

    data class Video(
        override val uri: Uri,
        override val displayName: String,
        override val dateTakenMillis: Long,
        val widthPx: Int,
        val heightPx: Int,
        val durationMillis: Long
    ) : MediaItem()
}
