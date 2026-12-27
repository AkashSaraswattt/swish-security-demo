# Swish Security Demo

Android demo of an **anti-clone startup gateway** with a Node.js verification backend.
On every cold start the app registers a hardware-backed (Keystore) identity, asks the backend to verify the installation, and only then opens the app. Cloned or unapproved installs are blocked.

## Layout

| Path | What it is |
|---|---|
| `app/` | Android app (Kotlin, package `dev.demo.swishsecuritydemo`): the gateway module in `com.swishapp.anticlone`, demo UI in `dev.demo.anticlonegateway` |
| `backend/` | Node.js verification server: registry, approval policy, key attestation verifier, tests |
| `docs/gateway-design.md` | Gateway flow, skipping prevention and integration notes |
| `start-demo.cmd` | Windows launcher for the backend on your Wi-Fi address |

## Run the backend on your Wi-Fi

Requires Node.js 20+ and OpenSSL (Git for Windows includes it).

```
start-demo.cmd            # or: node backend/start-lan.mjs
```

It binds only to your private Wi-Fi IPv4 address over HTTPS (port 8443) and accepts clients from the same subnet only. The first run creates a self-signed certificate in `backend/data/tls/` (git-ignored) and copies the **public** certificate into `app/src/main/res/raw/demo_backend_cert.pem`, which the app pins.

## Build and install the app

The backend URL is baked in at build time and must match the address printed by the backend:

```
gradle -PdemoBackendUrl=https://<your-wifi-ip>:8443 :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Create `local.properties` with your `sdk.dir`. If your Wi-Fi IP changes, the backend makes a new certificate, so rebuild and reinstall the app.

## Tests

```
node --test backend/        # backend
gradle :app:testDebugUnitTest
```

## Not committed

`local.properties`, build output, APKs, keystores, `backend/data/` (private TLS key and device registry), captures and evidence files are git-ignored. Mock integrity and auth only; debug signer only. See `docs/gateway-design.md` for production requirements.
