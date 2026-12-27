plugins { id("com.android.application") }  // AGP 9 built-in Kotlin; no third-party dependencies

android {
    namespace = "dev.demo.anticlonegateway"
    compileSdk = 37
    defaultConfig {
        applicationId = "dev.demo.swishsecuritydemo"   // independent demo identity (namespace kept for shared code)
        minSdk = 24
        targetSdk = 36
        versionCode = 8
        versionName = "0.8-demo"
        // LAN backend default, e.g. gradle -PdemoBackendUrl=https://192.168.1.9:8443 (empty = loopback fallbacks only)
        buildConfigField("String", "DEFAULT_BACKEND_URL", "\"" + ((project.findProperty("demoBackendUrl") as String?) ?: "") + "\"")
    }
    buildFeatures { buildConfig = true }
    buildTypes { release { isMinifyEnabled = false } }
}

dependencies { testImplementation("junit:junit:4.13.2") }  // JVM unit tests only
