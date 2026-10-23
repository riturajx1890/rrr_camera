package com.rrrcamera.app.ml

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Single owner for one ML model (design doc 04 §3). A LiteRT Interpreter is
 * not safe for concurrent run(), and closing it during run() is a native
 * use-after-free — both were possible before: scene detection runs in the
 * background after every shot on the same SegmentationEngine the next
 * Portrait shot uses.
 *
 * - [lease] runs one inference at a time per model (the mutex is FIFO).
 * - The model loads on the first lease, not at construction, so a plain
 *   photo never waits on a model load. A load that throws is not cached;
 *   the next lease tries again.
 * - [evict] queues behind any lease in progress, so it never closes a model
 *   that is in use. The next lease reloads it.
 *
 * Pure (no Android dependency) — unit-tested in ModelHostTest.
 */
class ModelHost<T : AutoCloseable>(private val load: () -> T) {
    private val mutex = Mutex()
    private var instance: T? = null // only touched while holding mutex

    suspend fun <R> lease(block: suspend (T) -> R): R = mutex.withLock {
        block(instance ?: load().also { instance = it })
    }

    suspend fun evict() {
        mutex.withLock {
            instance?.close()
            instance = null
        }
    }
}
