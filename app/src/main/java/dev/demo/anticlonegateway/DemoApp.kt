package dev.demo.anticlonegateway

import android.app.Application

/** Wires the reusable gateway into this placeholder app. A real integration replaces userId/integrity with real providers. */
class DemoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        BackendConfig.install(this)
    }
}
