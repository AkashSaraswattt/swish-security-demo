package com.swishapp.anticlone.gateway

/** Pure mapping from a verify response to the gateway's next step (JVM-testable; no Android types). */
enum class Next { CLEARED, REGISTER, BLOCKED_PENDING, BLOCKED, ERROR }

data class Verdict(val next: Next, val reason: String)

object GateDecision {
    fun classify(http: Int, code: String, reason: String, allowed: Boolean): Verdict = when {
        http == 200 && allowed -> Verdict(Next.CLEARED, "OK")
        http == 403 && code == "APPROVAL_REQUIRED" -> Verdict(Next.BLOCKED_PENDING, "APPROVAL_REQUIRED")
        // Server lost or revoked this install (e.g. backend restart): register once, then re-verify.
        http == 403 && code == "UNSUPPORTED_INSTANCE" && reason == "UNKNOWN_OR_REVOKED_INSTALL" -> Verdict(Next.REGISTER, reason)
        http == 403 && code == "UNSUPPORTED_INSTANCE" -> Verdict(Next.BLOCKED, reason.ifEmpty { "UNSUPPORTED_INSTANCE" })
        http == 409 && code == "INSTALL_LIMIT" -> Verdict(Next.BLOCKED, "INSTALL_LIMIT")
        else -> Verdict(Next.ERROR, "HTTP $http")   // 5xx, proxies, garbage: retryable, never "allowed"
    }
}

/** Process-local "gate passed" session. A restarted process starts un-cleared, so restored tasks and direct launches re-verify. */
class GateSession(private val ttlMs: Long, private val clock: () -> Long) {
    @Volatile private var clearedAt: Long? = null
    fun isCleared(): Boolean = clearedAt?.let { clock() - it in 0 until ttlMs } ?: false
    fun markCleared() { clearedAt = clock() }
    fun reset() { clearedAt = null }
    fun ageMs(): Long? = clearedAt?.let { clock() - it }
}
