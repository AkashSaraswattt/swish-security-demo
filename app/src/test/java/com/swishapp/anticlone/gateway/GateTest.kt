package com.swishapp.anticlone.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GateDecisionTest {
    private fun c(http: Int, code: String = "", reason: String = "", allowed: Boolean = false) = GateDecision.classify(http, code, reason, allowed)

    @Test fun only_an_explicit_allow_clears() {
        assertEquals(Next.CLEARED, c(200, allowed = true).next)
        assertEquals(Next.ERROR, c(200).next)                  // 200 without allowed:true (proxy page, garbage) is not access
        assertEquals(Next.ERROR, c(0).next)
        assertEquals(Next.ERROR, c(500).next)
        assertEquals(Next.ERROR, c(302).next)
    }

    @Test fun unapproved_install_is_blocked_pending() {
        val v = c(403, "APPROVAL_REQUIRED")
        assertEquals(Next.BLOCKED_PENDING, v.next); assertEquals("APPROVAL_REQUIRED", v.reason)
    }

    @Test fun unknown_install_registers_once_other_rejections_block() {
        assertEquals(Next.REGISTER, c(403, "UNSUPPORTED_INSTANCE", "UNKNOWN_OR_REVOKED_INSTALL").next)
        for (r in listOf("CLONE_SIGNALS", "INTEGRITY_APP", "BAD_SIGNATURE", "REPLAY", "STALE_REQUEST", "BAD_NONCE")) {
            assertEquals(r, Next.BLOCKED, c(403, "UNSUPPORTED_INSTANCE", r).next)
        }
        assertEquals(Next.BLOCKED, c(409, "INSTALL_LIMIT").next)
    }
}

class GateSessionTest {
    @Test fun not_cleared_until_marked_and_expires() {
        var now = 1_000L
        val s = GateSession(ttlMs = 600) { now }
        assertFalse(s.isCleared())
        s.markCleared(); assertTrue(s.isCleared())
        now += 599; assertTrue(s.isCleared())
        now += 1; assertFalse(s.isCleared())        // expired -> next foreground re-verifies
    }

    @Test fun reset_and_new_process_start_uncleared() {
        var now = 0L
        val s = GateSession(600) { now }
        s.markCleared(); s.reset(); assertFalse(s.isCleared())
        assertFalse(GateSession(600) { now }.isCleared())   // a fresh process has a fresh session
    }

    @Test fun clock_going_backwards_does_not_clear() {
        var now = 1_000L
        val s = GateSession(600) { now }
        s.markCleared(); now = 500; assertFalse(s.isCleared())
    }
}
