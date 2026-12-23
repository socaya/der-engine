# DER Mobile Clients

Two mobile targets, explicitly complementary (ADR-0041):

| Target | Tech | Purpose | Status |
|---|---|---|---|
| [`android/`](android/) | Kotlin + Jetpack Compose (native) | **CHW capture** -- Aggregate + Event + Tracker, offline-first, P2P mesh, bound to single OU | Primary mobile client |
| [`capacitor/`](capacitor/) | Capacitor WebView over the PWA | **Admin / supervisor read-mostly surfaces** -- browse, approve, review, monitor | Secondary; shares the client PWA codebase |

See [`android/README.md`](android/README.md) and [`capacitor/README.md`](capacitor/README.md) for per-target build / test / deploy details.

---

## Why two

Different use cases, different trade-offs.

**Native Android (`android/`)** -- the CHW capture target. Full access to platform APIs that matter for field work: biometric unlock, background sync workers, native WebRTC for P2P mesh, barcode scanners, notifications, Compose-first UI. Compiles against a modular Gradle setup (`app/` + `core/*` + `feature/*`). Owns the heaviest offline-first contracts.

**Capacitor WebView (`capacitor/`)** -- the admin / supervisor surface. Thin Chromium-powered wrap around the `client/runtime/` PWA. Operators who only need the read-mostly admin surface in a WebView get the same PWA behaviour (service worker, offline queue, app dispatch, Ed25519 signature verify) without a second codebase. Android 10+ ships Chromium >= 128 via the system WebView, so every `client/runtime/` capability runs unmodified.

**You can run both** on the same device -- they share nothing except the device's chosen DHIS2 server URL.

## Shared with the PWA

Both targets talk to the DER server via the same `/api/*` and `/edge-api/v1/*` surfaces. Both honour the single-OU binding (ADR-0015) and both verify signed app bundles (ADR-0037) when the device dispatches an app via the shell.

## Choosing a target

- **Field CHW on a provisioned clinic tablet** -> native Android.
- **Supervisor reviewing on-the-go via phone browser bookmarked to the PWA** -> PWA (no mobile wrap needed).
- **Supervisor on a locked-down kiosk Android that disallows installing PWAs** -> Capacitor wrap.

## Common invariants

- Both set `Origin:` to the DER server URL discovered during enrolment; the server scopes auth cookies accordingly.
- Both honour `DEVICE_REVOKED` status immediately -- the next sync write fails hard and the device wipes its local state.
- Neither commits `local.properties` / `capacitor.config.json` overrides -- each is `.gitignore`-covered.

## Build / deploy at a glance

```bash
# Native Android -- requires Android SDK + a JDK 21 toolchain
cd android && ./gradlew assembleRelease

# Capacitor WebView -- requires Node 20, Android SDK
cd capacitor && npm install && npx cap sync android && npx cap open android
```

Full detail in each subdirectory's README.

## Pointers

- Native client architecture + modular Gradle layout: [`android/README.md`](android/README.md)
- Capacitor compatibility matrix + WebView requirements: [`capacitor/README.md`](capacitor/README.md)
- Device enrolment protocol: [`client/runtime/src/device/`](../runtime/src/device/)
- P2P mesh (shared across PWA + native): [`client/runtime/src/p2p/`](../runtime/src/p2p/) + `android/core/p2p/`
- ADR-0041 (native Android client): `docs/architecture/decisions/0041-native-android-client.md`
