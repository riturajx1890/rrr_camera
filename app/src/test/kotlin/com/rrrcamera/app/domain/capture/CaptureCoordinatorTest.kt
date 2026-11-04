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
@OptIn(ExperimentalCoroutinesApi::class)
class CaptureCoordinatorTest {

    /** One shot whose two halves the test finishes when it chooses. */
    private class Shot(val result: String) {
        val frames = CompletableDeferred<Unit>()
        val saved = CompletableDeferred<Unit>()
        var processed = false
        val acquire: suspend () -> Unsaved<String> = {
            frames.await()
            val unsaved: Unsaved<String> = {
                processed = true
                saved.await()
                result
            }
            unsaved
        }
    }

    private fun TestScope.coordinator(maxUnsaved: Int = 2) =
        CaptureCoordinator<String>(backgroundScope, StandardTestDispatcher(testScheduler), maxUnsaved)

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
        val c = coordinator(maxUnsaved = 3)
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
        val c = coordinator(maxUnsaved = 2)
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
            val unsaved: Unsaved<String> = { error("out of memory") }
            unsaved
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
