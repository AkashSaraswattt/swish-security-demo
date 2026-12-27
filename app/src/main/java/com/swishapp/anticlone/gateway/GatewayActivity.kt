package com.swishapp.anticlone.gateway

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import kotlin.concurrent.thread

/**
 * The only LAUNCHER. Transparent (no UI) while it verifies in the background; it only shows something when the
 * network fails (retry). Approved -> main app; unapproved -> blocking screen. Never stays in the back stack.
 */
class GatewayActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { finishAffinity() }
        if (Gateway.isCleared()) openMain() else verify()   // warm re-open inside the session window skips the network
    }

    private fun verify() = thread {
        val r = Gateway.run(applicationContext)
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            when (r) {
                GateResult.Cleared -> { Gateway.markCleared(); openMain() }
                is GateResult.Blocked -> {
                    startActivity(Intent(this, UnsupportedInstanceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        .putExtra(UnsupportedInstanceActivity.EXTRA_REASON, r.reason)
                        .putExtra(UnsupportedInstanceActivity.EXTRA_PENDING_APPROVAL, r.pending)
                        .putExtra(UnsupportedInstanceActivity.EXTRA_ALLOW_RETRY, true))
                    finish()
                }
                is GateResult.Offline -> showRetry()
            }
        }
    }

    private fun openMain() {
        startActivity(Intent(this, Gateway.config.mainActivity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
    }

    private fun showRetry() {
        window.setBackgroundDrawable(ColorDrawable(Color.WHITE))
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(64, 64, 64, 64)
            addView(TextView(this@GatewayActivity).apply { text = "Can't verify this installation"; textSize = 20f; setTextColor(Color.BLACK); gravity = Gravity.CENTER })
            addView(TextView(this@GatewayActivity).apply { text = "Check your connection and try again."; textSize = 15f; setTextColor(Color.DKGRAY); gravity = Gravity.CENTER; setPadding(0, 24, 0, 32) })
            addView(Button(this@GatewayActivity).apply { text = "Retry"; setOnClickListener { recreate() } })
        })
    }

    @Deprecated("Gateway is never part of the back stack; Back leaves the app")
    override fun onBackPressed() { finishAffinity() }
}
