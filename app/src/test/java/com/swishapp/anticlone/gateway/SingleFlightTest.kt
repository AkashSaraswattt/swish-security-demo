package com.swishapp.anticlone.gateway

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SingleFlightTest {
    @Test fun concurrentCallersShareOneExecution() {
        val sf = SingleFlight<Int>(); val runs = AtomicInteger(); val started = CountDownLatch(1); val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(6)
        val futures = List(6) { pool.submit<Int> { sf.run { runs.incrementAndGet(); started.countDown(); release.await(5, TimeUnit.SECONDS); 42 } } }
        assertTrue(started.await(5, TimeUnit.SECONDS)); Thread.sleep(150)      // let the other callers pile up behind the first
        release.countDown()
        futures.forEach { assertEquals(42, it.get(5, TimeUnit.SECONDS)) }
        assertEquals(1, runs.get()); pool.shutdown()
    }

    @Test fun nextCallAfterCompletionRunsAgain() {
        val sf = SingleFlight<Int>(); val runs = AtomicInteger()
        sf.run { runs.incrementAndGet() }; sf.run { runs.incrementAndGet() }
        assertEquals(2, runs.get())
    }

    @Test fun failureIsSharedThenCleared() {
        val sf = SingleFlight<Int>()
        try { sf.run { throw IllegalStateException("boom") }; throw AssertionError("expected") } catch (e: IllegalStateException) { assertEquals("boom", e.message) }
        assertEquals(7, sf.run { 7 })
    }
}
