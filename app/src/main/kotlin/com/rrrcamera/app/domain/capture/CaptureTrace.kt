package com.rrrcamera.app.domain.capture

import android.os.Build
import android.os.Trace
import java.util.concurrent.atomic.AtomicInteger

/**
 * Trace markers for the capture timings in design doc 01 §1 (plan Phase 5.4):
 * shutter → frames taken, processing, and each processing stage show up as
 * `rrr:` slices in a Perfetto / Android Studio system trace, and a
 * Macrobenchmark can read them with TraceSectionMetric. Async sections,
 * because a coroutine may resume on another thread. No-op below API 29 and
 * in JVM tests.
 */
internal object CaptureTrace {
    private val cookies = AtomicInteger()

    suspend fun <T> section(name: String, block: suspend () -> T): T {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return block()
        val label = "rrr:$name".take(MAX_NAME)
        val cookie = cookies.incrementAndGet()
        Trace.beginAsyncSection(label, cookie)
        try {
            return block()
        } finally {
            Trace.endAsyncSection(label, cookie)
        }
    }

    private const val MAX_NAME = 127
}
