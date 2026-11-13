package com.rrrcamera.app.domain.capture

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Taking frames vs processing them (design doc 03 §3.5), with both halves held or failed at will. */
private const val MB = 1024L * 1024L

@OptIn(ExperimentalCoroutinesApi::class)
class CaptureCoordinatorTest {

    /** One shot whose two halves the test finishes when it chooses. */
    private class Shot(val result: String, val bytes: Long = 4 * MB) {
        val frames = CompletableDeferred<Unit>()
        val saved = CompletableDeferred<Unit>()
        var processed = false
        val acquire: suspend () -> Taken<String> = {
            frames.await()
            Taken(bytes) {
                processed = true
                saved.await()
                result
            }
        }
    }

    private fun TestScope.coordinator(maxShots: Int = 2, maxBytes: Long = 64 * MB) =
        CaptureCoordinator<String>(backgroundScope, QueueLimits(maxBytes, maxShots), StandardTestDispatcher(testScheduler))

    @Test
    fun `the shutter is free again once the frames are in, while processing still runs`() = runTest {
        val c = coordinator()
        val shot = Shot("a")
        assertTrue(c.submit("a", shot.acquire))
        runCurrent()
        assertTrue(c.isAcquiring.value)
        assertFalse(c.canShoot.value)

        shot.frames.complete(Unit)
        runCurrent()
        assertFalse(c.isAcquiring.value)
        assertTrue("shutter usable during processing", c.canShoot.value)
        assertEquals(1, c.processingCount.value)

        shot.saved.complete(Unit)
        runCurrent()
        assertEquals(0, c.processingCount.value)
        assertEquals("a", c.lastSaved.value?.outcome)
    }

    @Test
    fun `a second press while frames are being taken is ignored`() = runTest {
        val c = coordinator()
        c.submit("a", Shot("a").acquire)
        runCurrent()
        assertFalse(c.submit("b", Shot("b").acquire))
    }

    @Test
    fun `shots are processed one at a time, in order`() = runTest {
        val c = coordinator(maxShots = 3)
        val first = Shot("first")
        val second = Shot("second")
        first.frames.complete(Unit)
        second.frames.complete(Unit)
        c.submit("first", first.acquire)
        runCurrent()
        c.submit("second", second.acquire)
        runCurrent()
        assertTrue(first.processed)
        assertFalse("waits for the first to finish", second.processed)

        first.saved.complete(Unit)
        runCurrent()
        assertTrue(second.processed)
        assertEquals("first", c.lastSaved.value?.outcome)
        second.saved.complete(Unit)
        runCurrent()
        assertEquals("second", c.lastSaved.value?.outcome)
    }

    @Test
    fun `too many unsaved shots make the shutter wait until one is saved`() = runTest {
        val c = coordinator(maxShots = 2)
        val shots = listOf(Shot("1"), Shot("2"))
        shots.forEach { shot ->
            shot.frames.complete(Unit)
            c.submit(shot.result, shot.acquire)
            runCurrent()
        }
        assertFalse(c.canShoot.value)
        assertTrue(c.isWaitingForProcessing.value)
        assertFalse(c.submit("3", Shot("3").acquire))

        shots[0].saved.complete(Unit)
        runCurrent()
        assertTrue(c.canShoot.value)
    }

    @Test
    fun `big waiting bursts pause the shutter before the shot count does`() = runTest {
        val c = coordinator(maxShots = 6, maxBytes = 64 * MB)
        val night = Shot("night", bytes = 50 * MB).apply { frames.complete(Unit) }
        c.submit("night", night.acquire)
        runCurrent()
        assertTrue("50 of 64 MB waiting: still room", c.canShoot.value)
        val second = Shot("night 2", bytes = 50 * MB).apply { frames.complete(Unit) }
        c.submit("night 2", second.acquire)
        runCurrent()
        assertTrue(c.isWaitingForProcessing.value)
        assertFalse(c.submit("3", Shot("3").acquire))

        night.saved.complete(Unit)
        runCurrent()
        assertTrue("its bytes are released once saved", c.canShoot.value)
    }

    @Test
    fun `many small photos fit where the old two-shot limit stopped them`() = runTest {
        val c = coordinator(maxShots = 6, maxBytes = 64 * MB)
        repeat(5) { i ->
            val shot = Shot("$i").apply { frames.complete(Unit) }
            assertTrue("photo $i accepted", c.submit("$i", shot.acquire))
            runCurrent()
        }
        assertEquals(5, c.processingCount.value)
        assertTrue(c.canShoot.value)
    }

    @Test
    fun `the byte limit follows the heap within its bounds`() {
        assertEquals(16 * MB, QueueLimits.forHeap(64 * MB).maxBytes)
        assertEquals(512 * MB * 12 / 100, QueueLimits.forHeap(512 * MB).maxBytes)
        assertEquals(96 * MB, QueueLimits.forHeap(2048 * MB).maxBytes)
    }

    @Test
    fun `a failure taking the frames frees the shutter and is kept until dismissed`() = runTest {
        val c = coordinator()
        c.submit("broken") { error("camera gone") }
        runCurrent()
        assertTrue(c.canShoot.value)
        assertEquals(0, c.processingCount.value)
        assertEquals("broken", c.failure.value?.name)
        c.dismissFailure()
        assertNull(c.failure.value)
    }

    @Test
    fun `a processing failure is reported and the next shot still saves`() = runTest {
        val c = coordinator()
        c.submit("bad") {
            Taken(0L) { error("out of memory") }
        }
        runCurrent()
        assertEquals("bad", c.failure.value?.name)
        assertEquals(0, c.processingCount.value)

        val good = Shot("good").apply { frames.complete(Unit); saved.complete(Unit) }
        assertTrue(c.submit("good", good.acquire))
        runCurrent()
        assertEquals("good", c.lastSaved.value?.outcome)
    }
}
