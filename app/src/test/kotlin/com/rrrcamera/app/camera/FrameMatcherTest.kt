package com.rrrcamera.app.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameMatcherTest {

    private fun bytes(v: Int) = byteArrayOf(v.toByte())

    @Test
    fun `image is delivered to the job whose request started at its timestamp`() {
        val matcher = FrameMatcher()
        var got: ByteArray? = null
        val job = matcher.begin { got = it.getOrThrow() }
        matcher.onStarted(job, timestamp = 100)
        matcher.onImage(timestamp = 100, bytes = bytes(1))
        assertArrayEquals(bytes(1), got)
        assertFalse(matcher.isWaiting(job))
    }

    @Test
    fun `late image from a timed-out job never reaches the next job`() {
        // Regression: no timeout existed; a stuck capture hung the shutter,
        // and a late image could race the next shot.
        val matcher = FrameMatcher()
        val results = mutableListOf<Pair<String, ByteArray>>()
        val first = matcher.begin { results += "first" to it.getOrThrow() }
        matcher.onStarted(first, timestamp = 100)
        matcher.cancel(first) // timeout

        val second = matcher.begin { results += "second" to it.getOrThrow() }
        matcher.onStarted(second, timestamp = 200)
        matcher.onImage(timestamp = 100, bytes = bytes(1)) // first's late image
        assertTrue(results.isEmpty())

        matcher.onImage(timestamp = 200, bytes = bytes(2))
        assertEquals(1, results.size)
        assertEquals("second", results[0].first)
        assertArrayEquals(bytes(2), results[0].second)
    }

    @Test
    fun `image arriving before its onCaptureStarted is still matched`() {
        val matcher = FrameMatcher()
        var got: ByteArray? = null
        val job = matcher.begin { got = it.getOrThrow() }
        matcher.onImage(timestamp = 300, bytes = bytes(3))
        matcher.onStarted(job, timestamp = 300)
        assertArrayEquals(bytes(3), got)
    }

    @Test
    fun `early image buffer is bounded`() {
        val matcher = FrameMatcher(maxBuffered = 2)
        for (t in 1L..5L) matcher.onImage(t, bytes(t.toInt()))
        var got: Result<ByteArray>? = null
        val job = matcher.begin { got = it }
        matcher.onStarted(job, timestamp = 1) // evicted long ago
        assertEquals(null, got)
        assertTrue(matcher.isWaiting(job))
    }

    @Test
    fun `failure is delivered once and a later image is dropped`() {
        val matcher = FrameMatcher()
        val results = mutableListOf<Result<ByteArray>>()
        val job = matcher.begin { results += it }
        matcher.onStarted(job, timestamp = 10)
        matcher.onFailed(job, IllegalStateException("capture failed"))
        matcher.onImage(timestamp = 10, bytes = bytes(1))
        assertEquals(1, results.size)
        assertTrue(results[0].isFailure)
    }

    @Test
    fun `cancel is idempotent`() {
        val matcher = FrameMatcher()
        val job = matcher.begin { error("must not deliver") }
        matcher.cancel(job)
        matcher.cancel(job)
        matcher.onStarted(job, 1)
        matcher.onImage(1, bytes(1))
        assertFalse(matcher.isWaiting(job))
    }
}
