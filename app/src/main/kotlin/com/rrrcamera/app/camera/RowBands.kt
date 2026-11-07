package com.rrrcamera.app.camera

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Pixel work that runs on several cores. Most rrr image stages were plain
 * loops on one core: on the vivo a 12 MP clean-up took 8.2 s that way and
 * an 8-core phone sat idle. Bands are handed out from a queue, so a slow band
 * doesn't hold the others up.
 */

/** Cores for one image stage: leaves the rest for the preview, the UI and the camera thread. */
internal const val IMAGE_THREADS = 4

/**
 * Runs [band] over [0, height) in bands of [bandRows] rows (the last may be
 * shorter) on up to [threads] cores. Each band must touch only its own rows
 * of any shared output. Returns when every band is done.
 */
internal suspend fun forRowBands(height: Int, bandRows: Int, threads: Int = IMAGE_THREADS, band: (y0: Int, y1: Int) -> Unit) = coroutineScope {
    require(bandRows > 0) { "bandRows must be positive" }
    val starts = Channel<Int>(Channel.UNLIMITED)
    (0 until height step bandRows).forEach { starts.trySend(it) }
    starts.close()
    repeat(threads.coerceIn(1, Runtime.getRuntime().availableProcessors())) {
        launch(Dispatchers.Default) {
            for (y0 in starts) band(y0, minOf(height, y0 + bandRows))
        }
    }
}
