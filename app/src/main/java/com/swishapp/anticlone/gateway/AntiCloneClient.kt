package com.swishapp.anticlone.gateway

import android.content.Context
import com.swishapp.anticlone.CloneSignalCollector
import com.swishapp.anticlone.CloneSignals
import com.swishapp.anticlone.KeystoreIdentity
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class Resp(val code: Int, val json: JSONObject, val note: String? = null)

/** Demo-only simulation switches. Real detection always runs; these only override what is REPORTED. */
data class Sim(val clonerSignals: Boolean = false, val unrecognizedApp: Boolean = false, val clockSkewSec: Long = 0)

/** Client for the local MOCK backend (protocol identical to AntiClone-MVP). Blocking calls: run off the UI thread. */
class AntiCloneClient(private val ctx: Context, private val baseUrls: List<String>, private val userId: String) {
    private var registeredId: String? = null
    /** Server-confirmed ID, else derived locally from the Keystore public key (same hash the server uses), so it survives restarts. */
    val installId: String? get() = if (!KeystoreIdentity.exists()) null else registeredId ?: KeystoreIdentity.installId()
    /** Integrity token source. Default = local mock; production plugs in a Play Integrity token bound to the nonce. */
    @Volatile var integrityToken: () -> String = { "mock:pass" }
    @Volatile var sim = Sim()
    private val clock = ClockSync { System.currentTimeMillis() / 1000 + sim.clockSkewSec }

    /** Real signals, optionally overridden by the simulation (two hard signals, as a cloned environment would report). */
    fun signals(): CloneSignals {
        val real = CloneSignalCollector.collect(ctx)
        return if (sim.clonerSignals) real.copy(knownClonerHost = true, dataDirMismatch = true) else real
    }

    // MOCK integrity (matches the mock backend). Production uses Play Integrity.
    private fun token() = if (sim.unrecognizedApp) "mock:unrecognized" else integrityToken()

    private fun challenge(): JSONObject {
        val j = request("POST", "/v1/anticlone/challenge", "{}", emptyMap()).json
        j.optLong("serverTime", -1).takeIf { it > 0 }?.let { clock.update(it) } // clock-skew correction
        return j
    }

    /** Attestation experiment: fresh test key + server challenge; the server returns trusted / untrusted / inconclusive. */
    fun attestDiag(): Resp {
        val nonce = challenge().getString("nonce")
        val ev = AttestationDiag.collect(nonce.toByteArray())
        val body = JSONObject().put("nonce", nonce).put("publicKey", ev.publicKeyB64).put("chain", JSONArray(ev.chain))
            .put("reported", JSONObject().put("package", ctx.packageName).put("androidUser", android.os.Process.myUid() / 100000)
                .put("sdk", android.os.Build.VERSION.SDK_INT).apply { ev.error?.let { put("error", it) } })
        return request("POST", "/v1/anticlone/attest-diag", body.toString(), emptyMap())
    }

    fun register(recoveryToken: String? = null): Resp {
        val nonce = challenge().getString("nonce")
        KeystoreIdentity.ensureKey(nonce.toByteArray())
        val pub = KeystoreIdentity.publicKeyB64()
        val body = JSONObject()
            .put("publicKey", pub).put("nonce", nonce)
            .put("integrityToken", token())
            .put("signals", signalsJson(signals()))
            .put("attestation", JSONArray(KeystoreIdentity.attestationChain()))
            .put("signature", KeystoreIdentity.sign("register\n$userId\n$nonce\n$pub".toByteArray()))
        if (recoveryToken != null) body.put("recoveryToken", recoveryToken)
        val r = request("POST", "/v1/anticlone/register", body.toString(), mapOf("X-User-Id" to userId))
        if (r.code == 200) registeredId = r.json.optString("installId")
        return r
    }

    /** Account recovery / device migration. Demo: X-Reauth stands in for a fresh OTP login (real auth required in production). */
    fun recover(): Resp {
        val b = request("POST", "/v1/anticlone/recovery/begin", "{}", mapOf("X-User-Id" to userId, "X-Reauth" to "ok"))
        if (b.code != 200) return b
        return register(b.json.getString("recoveryToken"))
    }

    /** Signed request: METHOD \n PATH \n TS \n base64(sha256(body)). Retries once after a clock sync on STALE_REQUEST. */
    fun signed(method: String, path: String, body: String = "", extra: Map<String, String> = emptyMap()): Resp {
        val first = signedOnce(method, path, body, extra)
        if (first.code == 403 && first.json.optString("reason") == "STALE_REQUEST") {
            challenge() // refresh serverTime -> corrected offset
            val again = signedOnce(method, path, body, extra)
            return again.copy(note = "Device clock was off; corrected from server time and retried once.")
        }
        return first
    }

    private fun signedOnce(method: String, path: String, body: String, extra: Map<String, String> = emptyMap()): Resp {
        val id = installId ?: return Resp(0, JSONObject().put("error", "not registered"))
        val ts = clock.now().toString()
        val h = android.util.Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(body.toByteArray()), android.util.Base64.NO_WRAP)
        val sig = KeystoreIdentity.sign("$method\n$path\n$ts\n$h".toByteArray())
        return request(method, path, body, mapOf("X-Install-Id" to id, "X-Timestamp" to ts, "X-Signature" to sig) + extra)
    }

    // ---- primary-installation approval (only active when the backend runs with approval enabled) ----
    private val appr = "/v1/anticlone/approvals"

    /** A pending install asks to be approved. */
    fun requestApproval(): Resp = signed("POST", "$appr/request", "{}")

    /** Pending install approves itself after fresh strong auth (demo: X-Reauth stands in for OTP) and the server cooldown. */
    fun approveSelfWithReauth(): Resp = signed("POST", "$appr/reauth", "{}", mapOf("X-User-Id" to userId, "X-Reauth" to "ok"))

    /** Primary install lists and approves requesting installs. The user must confirm each install ID in a real UI. */
    fun approvePending(): Resp {
        val list = signed("GET", "$appr/pending")
        if (list.code != 200) return list
        val ids = list.json.getJSONArray("pending")
        val done = JSONArray()
        for (i in 0 until ids.length()) {
            val id = ids.getJSONObject(i).getString("installId")
            val r = signed("POST", "$appr/decide", JSONObject().put("installId", id).put("decision", "approve").toString())
            done.put(JSONObject().put("installId", id).put("http", r.code))
        }
        return Resp(200, JSONObject().put("pendingSeen", ids.length()).put("approved", done))
    }

    fun verify(): Resp {
        val nonce = challenge().getString("nonce")
        val body = JSONObject().put("nonce", nonce).put("integrityToken", token())
            .put("signals", signalsJson(signals()))
        return signed("POST", "/v1/anticlone/verify", body.toString())
    }

    /** Wire format. clonerInstalled is local/advisory and intentionally not sent. */
    fun signalsJson(s: CloneSignals) = JSONObject()
        .put("knownClonerHost", s.knownClonerHost).put("dataDirMismatch", s.dataDirMismatch)
        .put("virtualMapsHit", s.virtualMapsHit).put("processNameMismatch", s.processNameMismatch)
        .put("secondaryProfile", s.secondaryProfile).put("workProfile", s.workProfile).put("emulator", s.emulator)

    @Volatile private var activeBase: String? = null

    /** Tries the last working base URL first, then the others. Connectivity failures surface as IOException. */
    private fun request(method: String, path: String, body: String, headers: Map<String, String>): Resp {
        var last: java.io.IOException? = null
        for (base in listOfNotNull(activeBase) + baseUrls.filter { it != activeBase }) {
            try { return requestOnce(base, method, path, body, headers).also { activeBase = base } }
            catch (e: java.io.IOException) { last = e }
        }
        throw last ?: java.io.IOException("no base URL configured")
    }

    private fun requestOnce(baseUrl: String, method: String, path: String, body: String, headers: Map<String, String>): Resp {
        val c = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method; c.connectTimeout = 5000; c.readTimeout = 5000
            c.setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body.isNotEmpty()) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            return Resp(code, runCatching { JSONObject(text) }.getOrDefault(JSONObject()))
        } finally { c.disconnect() }
    }
}
