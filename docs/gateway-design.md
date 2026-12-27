# AntiClone-Gateway: invisible startup security gateway
Copy of the frozen `AntiClone-Host` (kept unchanged) with the manual demo UI replaced by an automatic gateway. Package `dev.demo.anticlonegateway`. The backend retains the Host approval policy and attestation verifier. Its demo attestation allow-list accepts the Gateway package with the approved Android Debug signer.

## Flow
`Launcher → GatewayActivity` (transparent, no UI) → background: register if needed (Keystore identity + attestation challenge) → signed `/verify` → 
- **allowed** → `MainAppActivity` (placeholder app), gateway removed from the back stack; no verification screen;
- **APPROVAL_REQUIRED** → installation approval instructions and "Check again". A pending installation requests approval from the primary automatically;
- **rejected** → blocking screen with the standard unsupported-instance warning. Back leaves either blocking screen;
- **network/5xx/garbage** → fail closed: "Can't verify this installation" + Retry.

## Reusable module (`com.swishapp.anticlone.gateway`, plus `com.swishapp.anticlone` identity/signals)
1. `Gateway.install(GatewayConfig(baseUrls, userId, mainActivity, integrityToken, sessionTtlMs))` in `Application.onCreate` (see `DemoApp`).
2. `GatewayActivity` is the only LAUNCHER; the app's real entry activity is `exported=false`.
3. First line of every protected activity: `if (!Gateway.guard(this)) return` (see `MainAppActivity`; also in `onResume` for session expiry, default 15 min).
Swap-ins for a real integration: `userId` → real auth, `integrityToken` → Play Integrity token bound to the nonce, `baseUrls` → HTTPS backend.

## Skipping prevention
Only the gateway is exported; the main activity self-guards with an in-memory, per-process session, so a restarted process, restored task or direct launch re-verifies (Back never lands on the main app without a passed gate). Registration record: AES-GCM under a non-exportable Keystore key, AAD-bound, tied to the Keystore install ID; tampered state is discarded; it is only a cache (the server is asked every cold start); `allowBackup=false`.

## Diagnostics (debug builds only)
Separate launcher "AntiClone Diagnostics": register/signed/verify/recover, attestation, approval buttons, simulation switches, "open main directly (skip-gate test)".

## Build, run
Build: `gradle.bat --offline --no-daemon :app:assembleDebug :app:testDebugUnitTest` → `app/build/outputs/apk/debug/app-debug.apk`.
Backend: `ANTICLONE_APPROVAL=1 ANTICLONE_COOLDOWN_MS=0 PORT=8089 node backend/server.mjs`. Debug app tries `127.0.0.1:8089` (phone via `adb reverse tcp:8089 tcp:8089`) then `10.0.2.2:8089` (emulator).
## Limits
Cold start still shows the system splash icon (Android 12+). Offline = no access (no grace period). A warm re-open inside the session window skips the network. Mock integrity/auth; debug signer only. See `../AntiClone-Host/HANDOVER.md` for production requirements.
