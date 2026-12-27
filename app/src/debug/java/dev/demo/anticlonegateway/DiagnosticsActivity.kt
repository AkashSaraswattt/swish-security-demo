package dev.demo.anticlonegateway

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.security.keystore.KeyInfo
import android.view.WindowInsets
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.swishapp.anticlone.CloneSignalCollector
import com.swishapp.anticlone.KeystoreIdentity
import com.swishapp.anticlone.gateway.AntiCloneClient
import com.swishapp.anticlone.gateway.Gateway
import com.swishapp.anticlone.gateway.Resp
import com.swishapp.anticlone.gateway.Sim
import com.swishapp.anticlone.gateway.UnsupportedInstanceActivity
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import kotlin.concurrent.thread

/**
 * DIAGNOSTICS (debug builds only): manual verification, approval, attestation and simulation controls. Not part of the user flow;
 * physical device: `adb reverse tcp:8088 tcp:8088` then base URL http://127.0.0.1:8088, see README).
 * Output lines are tagged [ACTUAL] (observed) or [SIMULATED] (a demo switch changed what was reported).
 */
class DiagnosticsActivity : Activity() {
    private lateinit var out: TextView
    private lateinit var simCloner: CheckBox
    private lateinit var simUnrecognized: CheckBox
    private lateinit var simClock: CheckBox
    private val client by lazy { AntiCloneClient(this, intent.getStringExtra("baseUrl")?.let { listOf(it) } ?: Gateway.config.baseUrls, Gateway.config.userId()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 48, 32, 32) }
        // Result view first: it must be visible without scrolling after each action.
        out = TextView(this).apply { textSize = 13f; setTextIsSelectable(true); setPadding(0, 0, 0, 24); minLines = 6 }
        col.addView(out)
        fun btn(label: String, action: () -> Unit) = col.addView(Button(this).apply { text = label; setOnClickListener { action() } })
        fun box(label: String) = CheckBox(this).apply { text = label }.also { col.addView(it) }
        simCloner = box("SIMULATE cloner signals (reports knownClonerHost + dataDirMismatch)")
        simUnrecognized = box("SIMULATE unrecognized / re-signed app (mock integrity verdict)")
        simClock = box("SIMULATE device clock +10 min")
        btn("1. Register this installation") { run { client.register() } }
        btn("2. Signed request (protected route)") { run { client.signed("GET", "/v1/protected/ping") } }
        btn("3. Verify integrity + signals") { run { client.verify() } }
        btn("4. Recover access (migrate to this device)") { run { client.recover() } }
        btn("5. Attestation evidence (fresh test key)") { run { client.attestDiag() } }
        btn("6. Request approval (this install is pending)") { run { client.requestApproval() } }
        btn("7. Approve this install with re-auth (demo OTP)") { run { client.approveSelfWithReauth() } }
        btn("8. Primary: approve pending installs") { run { client.approvePending() } }
        val urlBox = EditText(this).apply { hint = "https://192.168.x.x:8443 (backend URL)"; setSingleLine(); setText(BackendConfig.saved(this@DiagnosticsActivity) ?: "") }
        col.addView(urlBox)
        btn("Save backend URL (empty = default)") {
            val u = urlBox.text.toString().trim()
            if (u.isNotEmpty() && !BackendConfig.valid(u, true)) show("[ACTUAL] Rejected: use https://host:port") else {
                BackendConfig.save(this, u); BackendConfig.install(applicationContext); show("[ACTUAL] Backend URLs: " + Gateway.config.baseUrls.joinToString(", ") + "\nRestart the app to re-run the gateway.")
            }
        }
        btn("Show installation identity") { show("[ACTUAL]\n" + identity()) }
        btn("Show real environment signals") { show("[ACTUAL] ${CloneSignalCollector.collect(this).let { "$it\nhardCount=${it.hardCount()}" }}") }
        btn("Open main app directly (skip-gate test)") { startActivity(Intent(this, MainAppActivity::class.java)) }   // same uid: like a restored task in a fresh process
        btn("Reset identity (delete Keystore key)") { KeystoreIdentity.reset(); show("[ACTUAL] Identity deleted.") }
        setContentView(ScrollView(this).apply {
            addView(col)
            clipToPadding = false
            // API 35+ draws edge-to-edge: pad the content by the system bars / cutout so the top button stays tappable.
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(i.left, i.top, i.right, i.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        })
        show("Diagnostics (debug only). Backend URLs: " + Gateway.config.baseUrls.joinToString(", "))
    }

    @Volatile private var seq = 0
    // Sequence number lets a tester (or UI automation) tell a fresh result from a stale one.
    private fun show(s: String) { val n = ++seq; runOnUiThread { out.text = "#$n $s" } }

    private fun tag(sim: Sim): String {
        val on = listOfNotNull("cloner signals".takeIf { sim.clonerSignals }, "unrecognized app".takeIf { sim.unrecognizedApp },
            "clock +10 min".takeIf { sim.clockSkewSec != 0L })
        return if (on.isEmpty()) "[ACTUAL]" else "[SIMULATED: ${on.joinToString()}]"
    }

    private fun run(call: () -> Resp) {
        val sim = Sim(simCloner.isChecked, simUnrecognized.isChecked, if (simClock.isChecked) 600 else 0)
        thread { runRequest(sim, call) }
    }

    private fun runRequest(sim: Sim, call: () -> Resp) {
        client.sim = sim
        val tag = tag(sim)
        val r = try { call() } catch (e: Exception) { show("$tag Network error: ${e.message}"); return }
        when {
            r.code == 403 && r.json.optString("code") == "UNSUPPORTED_INSTANCE" -> {
                show("$tag HTTP 403 UNSUPPORTED_INSTANCE (${r.json.optString("reason")})")
                startActivity(Intent(this, UnsupportedInstanceActivity::class.java)
                    .putExtra(UnsupportedInstanceActivity.EXTRA_MESSAGE, r.json.optString("message"))
                    .putExtra(UnsupportedInstanceActivity.EXTRA_REASON, r.json.optString("reason"))
                    .putExtra(UnsupportedInstanceActivity.EXTRA_SIMULATED, sim != Sim()))
            }
            r.code == 409 && r.json.optString("code") == "INSTALL_LIMIT" ->
                show("$tag HTTP 409 INSTALL_LIMIT\n${r.json.optString("message")}\nTap 4 to recover access.")
            else -> show("$tag HTTP ${r.code}\n${r.json.toString(2)}\ninstallId=${client.installId}" + (r.note?.let { "\nNOTE: $it" } ?: ""))
        }
    }

    private fun identity(): String {
        if (!KeystoreIdentity.exists()) return "No identity yet. Tap 1."
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = ks.getKey("swish_install_identity_v1", null) as PrivateKey
        val info = KeyFactory.getInstance(key.algorithm, "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java)
        @Suppress("DEPRECATION") val hw = info.isInsideSecureHardware
        val pub = KeystoreIdentity.publicKeyB64()
        return "Algorithm: ${key.algorithm} (P-256)\nInside secure hardware (TEE/StrongBox): $hw\n" +
            "Private key exportable: ${key.encoded != null}\nAttestation chain length: ${KeystoreIdentity.attestationChain().size}\n" +
            "Public key: ${pub.take(40)}…\nInstall ID (from server): ${client.installId ?: "unregistered"}"
    }
}
