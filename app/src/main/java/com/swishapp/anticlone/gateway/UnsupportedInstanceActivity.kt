package com.swishapp.anticlone.gateway

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Build
import android.view.Gravity
import android.window.OnBackInvokedDispatcher
import android.content.Intent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Blocking screen for a rejected installation. Back button closes the app instead of returning to the host UI. */
class UnsupportedInstanceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pendingApproval = intent.getBooleanExtra(EXTRA_PENDING_APPROVAL, false)
        val title = if (pendingApproval) "Installation approval required" else "Unsupported application instance"
        val message = if (pendingApproval) APPROVAL_MESSAGE else intent.getStringExtra(EXTRA_MESSAGE) ?: MESSAGE
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(64, 64, 64, 64); setBackgroundColor(Color.WHITE)
        }
        if (intent.getBooleanExtra(EXTRA_SIMULATED, false)) {
            root.addView(TextView(this).apply {
                text = "SIMULATED"
                textSize = 18f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(0xffa12932.toInt())
                gravity = Gravity.CENTER
            })
        }
        root.addView(TextView(this).apply {
            text = title; textSize = 22f; gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
        })
        root.addView(TextView(this).apply {
            text = message; textSize = 16f; gravity = Gravity.CENTER
            setPadding(0, 32, 0, 0); setTextColor(Color.DKGRAY)
        })
        root.addView(TextView(this).apply {
            text = intent.getStringExtra(EXTRA_REASON)?.let { "Reason code: $it" } ?: ""
            textSize = 12f; gravity = Gravity.CENTER; setPadding(0, 48, 0, 0); setTextColor(Color.GRAY)
        })
        if (intent.getBooleanExtra(EXTRA_ALLOW_RETRY, false)) {   // gateway: re-run the invisible check (e.g. after the primary approved)
            root.addView(Button(this).apply {
                text = "Check again"
                setOnClickListener { startActivity(Intent(this@UnsupportedInstanceActivity, GatewayActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) }
            })
        }
        setContentView(root)
        // Edge-to-edge (targetSdk 36): white background needs dark status/navigation icons to stay legible.
        @Suppress("DEPRECATION") run { window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR }
        root.setOnApplyWindowInsetsListener { v, ins -> v.setPadding(64, 64 + ins.systemWindowInsetTop, 64, 64 + ins.systemWindowInsetBottom); ins }
        // targetSdk 36 uses predictive back: onBackPressed() is no longer called, so register a back callback (API 33+).
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { finishAffinity() }
        }
    }

    @Deprecated("Blocking screen: leave the app rather than return to the host UI")
    override fun onBackPressed() { finishAffinity() }

    companion object {
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_REASON = "reason"
        const val EXTRA_PENDING_APPROVAL = "pendingApproval"
        const val EXTRA_ALLOW_RETRY = "allowRetry"
        const val EXTRA_SIMULATED = "simulated"
        const val MESSAGE = "Unsupported application instance. Please use the original application on your registered device."
        private const val APPROVAL_MESSAGE = "Approve this installation from your primary device, then select Check again."
    }
}
