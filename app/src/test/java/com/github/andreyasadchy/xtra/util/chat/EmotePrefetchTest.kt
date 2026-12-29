package com.github.andreyasadchy.xtra.util.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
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
        val running = AtomicInteger()
        val peak = AtomicInteger()
        val ready = List(2) { CompletableDeferred<Unit>() }
        val started = List(2) { AtomicInteger() }

        fun channel(id: Int) = launch(start = CoroutineStart.UNDISPATCHED) {
            EmotePrefetch.download(List(80) { "item$it" }) {
                val count = running.incrementAndGet()
                try {
                    peak.updateAndGet { maxOf(it, count) }
                    if (started[id].incrementAndGet() == 3) ready[id].complete(Unit)
                    awaitCancellation()
                } finally {
                    running.decrementAndGet()
                }
            }
        }

        withTimeout<Unit>(10_000) {
            val first = channel(0)
            ready[0].await()
            // A live second channel may acquire permits as soon as the first cancels.
            // Count concurrent workers, not cumulative starts during the handover.
            val second = channel(1)
            first.cancelAndJoin()
            ready[1].await()
            assertEquals(3, running.get())
            second.cancelAndJoin()
            assertEquals(0, running.get())
            assertEquals(3, peak.get())
            assertEquals(listOf(3, 3), started.map { it.get() })
            var next = 0
            EmotePrefetch.download(listOf("next")) { next++ }
            assertEquals(1, next)
        }
    }

    @Test fun newVersionOutsideInitialPageIsWarmedFirst() {
        val old = List(1000) { "asset$it" }
        val updated = old.dropLast(1) + "new-version"
        assertEquals(old.take(80), EmotePrefetch.prioritize(old, null))
        assertEquals("new-version", EmotePrefetch.prioritize(updated, old.toSet()).first())
        assertEquals(old.take(80), EmotePrefetch.prioritize(old, old.toSet()))
    }
}
