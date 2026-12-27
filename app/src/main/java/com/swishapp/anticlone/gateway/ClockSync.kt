package com.swishapp.anticlone.gateway

/** Corrects a skewed device clock using the server's `serverTime` (seconds). Pure, JVM-testable. */
class ClockSync(private val localNowSec: () -> Long = { System.currentTimeMillis() / 1000 }) {
    @Volatile var offsetSec: Long = 0
        private set

    fun update(serverTimeSec: Long) { offsetSec = serverTimeSec - localNowSec() }

    /** Timestamp to put in a signed request. */
    fun now(): Long = localNowSec() + offsetSec
}
