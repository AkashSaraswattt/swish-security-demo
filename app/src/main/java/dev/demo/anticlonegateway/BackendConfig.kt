package dev.demo.anticlonegateway

import android.content.Context
import android.content.pm.ApplicationInfo
import com.swishapp.anticlone.gateway.Gateway
import com.swishapp.anticlone.gateway.GatewayConfig

/**
 * Where the demo talks to its verification backend. Order: a URL saved on the device (debug Diagnostics screen), then the build default
 * (-PdemoBackendUrl=https://<lan-ip>:8443), then the debug-only loopback fallbacks (adb reverse / emulator host alias).
 * LAN URLs must be https; the pinned demo certificate is trusted through network_security_config.
 */
object BackendConfig {
    private const val PREFS = "demo_backend"
    fun saved(ctx: Context): String? = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("url", null)?.takeIf { it.isNotBlank() }
    fun save(ctx: Context, url: String?) { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply { if (url.isNullOrBlank()) remove("url") else putString("url", url.trim().trimEnd('/')) }.apply() }

    /** Only https (any host) or the loopback aliases (debug builds) are accepted; anything else is rejected rather than sent in cleartext. */
    fun valid(url: String, debuggable: Boolean) = url.startsWith("https://") && url.length > 10 ||
        debuggable && (url.startsWith("http://127.0.0.1") || url.startsWith("http://10.0.2.2"))

    fun urls(ctx: Context): List<String> {
        val debuggable = ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        val fallback = if (debuggable) listOf("http://127.0.0.1:8089", "http://10.0.2.2:8089") else listOf("https://anticlone.invalid")
        return (listOfNotNull(saved(ctx), BuildConfig.DEFAULT_BACKEND_URL.takeIf { it.isNotBlank() }).filter { valid(it, debuggable) } + fallback).distinct()
    }

    fun install(ctx: Context) = Gateway.install(GatewayConfig(
        baseUrls = urls(ctx),
        userId = { "swish-security-demo" },            // mock auth stand-in
        mainActivity = MainAppActivity::class.java,
    ))
}
