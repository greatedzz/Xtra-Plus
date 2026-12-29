package com.github.andreyasadchy.xtra.util.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class EmotePrefetchTest {
    @Test fun channelSwitchCancelsAllWorkersAndFreesTheBudget() = runBlocking {
        assertTrue(EmotePrefetch.START_DELAY_MS in 2000L..3000L)
        val ready = CompletableDeferred<Unit>()
        val started = AtomicInteger()
        val running = AtomicInteger()
        val jobs = List(2) {
            launch {
                EmotePrefetch.download(List(80) { "item$it" }) {
                    started.incrementAndGet()
                    if (running.incrementAndGet() == 3) ready.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        running.decrementAndGet()
                    }
                }
            }
        }
        withTimeout(5000) { ready.await() }
        jobs.forEach { it.cancel() }
        jobs.forEach { it.cancelAndJoin() }
        assertEquals(3, started.get())
        assertEquals(0, running.get())
        withTimeout(5000) {
            EmotePrefetch.download(listOf("next")) { started.incrementAndGet() }
        }
        assertEquals(4, started.get())
    }

    @Test fun newVersionOutsideInitialPageIsWarmedFirst() {
        val old = List(1000) { "asset$it" }
        val updated = old.dropLast(1) + "new-version"
        assertEquals(old.take(80), EmotePrefetch.prioritize(old, null))
        assertEquals("new-version", EmotePrefetch.prioritize(updated, old.toSet()).first())
        assertEquals(old.take(80), EmotePrefetch.prioritize(old, old.toSet()))
    }
}
