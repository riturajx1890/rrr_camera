package com.rrrcamera.app.ml

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelHostTest {

    private class FakeModel : AutoCloseable {
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        @Volatile var closed = false

        suspend fun run() {
            check(!closed) { "used after close" }
            val now = active.incrementAndGet()
            maxActive.accumulateAndGet(now) { a, b -> maxOf(a, b) }
            delay(5)
            check(!closed) { "closed while running" }
            active.decrementAndGet()
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun `concurrent leases never overlap on one model`() = runBlocking(Dispatchers.Default) {
        // Regression: scene detection and the next Portrait shot ran the
        // same SegmentationEngine interpreter at the same time.
        val model = FakeModel()
        val host = ModelHost { model }
        (1..20).map { async { host.lease { it.run() } } }.awaitAll()
        assertEquals(1, model.maxActive.get())
    }

    @Test
    fun `nothing loads until the first lease`() = runBlocking {
        val loads = AtomicInteger(0)
        val host = ModelHost { loads.incrementAndGet(); FakeModel() }
        assertEquals(0, loads.get())
        host.lease { }
        host.lease { }
        assertEquals(1, loads.get())
    }

    @Test
    fun `evict waits for the inference in progress`() = runBlocking(Dispatchers.Default) {
        val model = FakeModel()
        val host = ModelHost { model }
        val inside = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val lease = launch {
            host.lease {
                inside.complete(Unit)
                release.await()
                it.run()
            }
        }
        inside.await()
        val evict = launch { host.evict() }
        delay(20)
        assertFalse("evict closed a model that was in use", model.closed)
        release.complete(Unit)
        lease.join()
        evict.join()
        assertTrue(model.closed)
    }

    @Test
    fun `lease after evict reloads a fresh model`() = runBlocking {
        val models = mutableListOf<FakeModel>()
        val host = ModelHost { FakeModel().also { models += it } }
        host.lease { it.run() }
        host.evict()
        host.lease { it.run() }
        assertEquals(2, models.size)
        assertTrue(models[0].closed)
        assertFalse(models[1].closed)
    }

    @Test
    fun `a failed load is not cached`() = runBlocking {
        var attempts = 0
        val host = ModelHost {
            attempts++
            if (attempts == 1) error("asset missing") else FakeModel()
        }
        assertTrue(runCatching { host.lease { } }.isFailure)
        host.lease { it.run() }
        assertEquals(2, attempts)
    }

    @Test
    fun `evict is idempotent`() = runBlocking {
        val host = ModelHost { FakeModel() }
        host.evict()
        host.lease { }
        host.evict()
        host.evict()
    }
}
