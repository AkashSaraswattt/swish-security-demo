package com.swishapp.anticlone.gateway

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.swishapp.anticlone.KeystoreIdentity
import java.io.IOException

/**
 * Reusable startup security gateway. Integrate by: (1) `Gateway.install(GatewayConfig(...))` in Application.onCreate,
 * (2) declare [GatewayActivity] as the only LAUNCHER, (3) call `Gateway.guard(this)` first in every protected activity.
 */
data class GatewayConfig(
    /** Backend base URLs, tried in order (debug: adb-reverse loopback, then emulator host alias). */
    val baseUrls: List<String>,
    /** Account identity for the (mock) backend auth; production replaces this with real auth headers. */
    val userId: () -> String,
    /** The app's real entry screen, started after verification. Must be non-exported. */
    val mainActivity: Class<out Activity>,
    val integrityToken: () -> String = { "mock:pass" },
    /** How long a passed gate stays valid inside one process before the next foreground re-verifies. */
    val sessionTtlMs: Long = 15 * 60_000,
)

sealed class GateResult {
    object Cleared : GateResult()
    data class Blocked(val reason: String, val pending: Boolean) : GateResult()
    data class Offline(val detail: String) : GateResult()
}

object Gateway {
    private const val TAG = "AntiCloneGateway"
    lateinit var config: GatewayConfig; private set
    private lateinit var session: GateSession

    fun install(cfg: GatewayConfig) { config = cfg; session = GateSession(cfg.sessionTtlMs) { SystemClock.elapsedRealtime() } }

    fun isCleared() = session.isCleared()
    internal fun markCleared() = session.markCleared()
    fun sessionAgeMs() = session.ageMs()

    fun client(ctx: Context) = AntiCloneClient(ctx.applicationContext, config.baseUrls, config.userId()).also { it.integrityToken = config.integrityToken }

    /** First line of every protected activity: sends the user through the gateway unless this process already passed it. */
    fun guard(activity: Activity): Boolean {
        if (isCleared()) return true
        Log.i(TAG, "guard: ${activity.javaClass.simpleName} reached without a passed gate -> redirect")
        activity.startActivity(Intent(activity, GatewayActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        activity.finish()
        return false
    }

    private val flight = SingleFlight<GateResult>()

    /** Blocking network work; call off the UI thread. Overlapping callers share one execution (no duplicate register/verify). Fails closed. */
    fun run(ctx: Context): GateResult = flight.run { runOnce(ctx) }

    private fun runOnce(ctx: Context): GateResult {
        val client = client(ctx); val state = SecureState(ctx)
        try {
            val known = state.load()?.takeIf { it.installId == KeystoreIdentity.installId() }
            if (known == null) register(client, state)?.let { return it }
            var v = verify(client)
            if (v.next == Next.REGISTER) { register(client, state)?.let { return it }; v = verify(client) }
            Log.i(TAG, "gate: ${v.next} (${v.reason})")
            return when (v.next) {
                Next.CLEARED -> { state.load()?.let { state.save(it.copy(lastStatus = "approved")) }; GateResult.Cleared }
                Next.BLOCKED_PENDING -> {   // make the pending install visible to the primary, then block
                    runCatching { client.requestApproval() }
                    GateResult.Blocked(v.reason, pending = true)
                }
                Next.BLOCKED -> GateResult.Blocked(v.reason, pending = false)
                else -> GateResult.Offline(v.reason)
            }
        } catch (e: IOException) {
            Log.i(TAG, "gate: offline (${e.javaClass.simpleName})")
            return GateResult.Offline(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun verify(client: AntiCloneClient): Verdict {
        val r = client.verify()
        return GateDecision.classify(r.code, r.json.optString("code"), r.json.optString("reason"), r.json.optBoolean("allowed"))
    }

    /** Returns a terminal result, or null when registered (any status; verify decides access). */
    private fun register(client: AntiCloneClient, state: SecureState): GateResult? {
        val r = client.register()
        Log.i(TAG, "gate: register -> HTTP ${r.code}")
        return when {
            r.code == 200 -> { state.save(SecureState.Record(client.installId ?: "", System.currentTimeMillis(), r.json.optString("status", "registered"))); null }
            r.code == 409 && r.json.optString("code") == "INSTALL_LIMIT" -> GateResult.Blocked("INSTALL_LIMIT", pending = false)
            r.code == 403 && r.json.optString("code") == "UNSUPPORTED_INSTANCE" -> GateResult.Blocked(r.json.optString("reason"), pending = false)
            else -> GateResult.Offline("register: HTTP ${r.code}")
        }
    }
}
