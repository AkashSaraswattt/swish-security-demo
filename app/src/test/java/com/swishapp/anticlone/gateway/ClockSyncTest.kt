package com.swishapp.anticlone.gateway

import org.junit.Assert.assertEquals
import org.junit.Test

class ClockSyncTest {
    @Test fun fast_clock_is_corrected_to_server_time() {
        var local = 1_000L + 600
        val c = ClockSync { local }
        c.update(1_000L)
        assertEquals(-600L, c.offsetSec); assertEquals(1_000L, c.now())
        local += 30; assertEquals(1_030L, c.now())
    }
    @Test fun slow_clock_is_corrected() { val c = ClockSync { 400L }; c.update(1_000L); assertEquals(1_000L, c.now()) }
    @Test fun no_sync_means_local_time() { assertEquals(500L, ClockSync { 500L }.now()) }
}
