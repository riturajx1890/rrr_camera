package com.rrrcamera.app.camera

/**
 * Pairs JPEG images with the still request that produced them, by sensor
 * timestamp (onCaptureStarted and Image.timestamp report the same value).
 * Part of the acquisition protocol in design doc 03 §3.2.3.
 *
 * Why it exists: a timed-out or cancelled capture's image can still arrive
 * later. Before, each shot swapped the ImageReader listener, so a late image
 * either sat unread in the reader (filling its 3-image queue) or raced the
 * next shot. Now the session has one permanent listener that closes every
 * Image straight away and hands the bytes here; an image is delivered only
 * to the job whose own request started at that timestamp, and only while
 * that job is still waiting.
 *
 * Not thread-safe: confined to the camera thread, like the rest of
 * CameraEngine's session state. Pure — unit-tested in FrameMatcherTest.
 */
internal class FrameMatcher(private val maxBuffered: Int = 4) {

    private var nextJobId = 0L
    private val waiting = HashMap<Long, (Result<ByteArray>) -> Unit>()

    // timestamp -> job, for requests that started but whose image hasn't arrived.
    private val started = object : LinkedHashMap<Long, Long>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Long>?) = size > maxBuffered * 4
    }

    // Images that arrived before their request's onCaptureStarted (rare, but
    // callback order isn't guaranteed). Bounded, oldest dropped.
    private val early = object : LinkedHashMap<Long, ByteArray>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?) = size > maxBuffered
    }

    /** Registers a new capture; [onResult] is called at most once. Returns the job id for the request's callbacks. */
    fun begin(onResult: (Result<ByteArray>) -> Unit): Long {
        val jobId = ++nextJobId
        waiting[jobId] = onResult
        return jobId
    }

    fun onStarted(jobId: Long, timestamp: Long) {
        val image = early.remove(timestamp)
        if (image != null) deliver(jobId, Result.success(image)) else started[timestamp] = jobId
    }

    fun onImage(timestamp: Long, bytes: ByteArray) {
        val jobId = started.remove(timestamp)
        if (jobId != null) deliver(jobId, Result.success(bytes)) else early[timestamp] = bytes
    }

    fun onFailed(jobId: Long, error: Throwable) {
        deliver(jobId, Result.failure(error))
    }

    /** Timeout or cancellation: the job's late image, if any, is dropped from now on. Idempotent. */
    fun cancel(jobId: Long) {
        waiting.remove(jobId)
    }

    fun isWaiting(jobId: Long): Boolean = jobId in waiting

    private fun deliver(jobId: Long, result: Result<ByteArray>) {
        waiting.remove(jobId)?.invoke(result)
    }
}
