# Auto Pass (Gen5W · Standalone NEMESIS) — by Digilog-ELM

Automatically passes the initial boot safety disclaimer ("Agree" / `ConsentScreenUI`) screen on Hyundai/Kia/Genesis Gen5W head units (Android 4.4.2 KitKat, rooted, **NEMESIS standalone — no HMG-API required**).

## Highlights (v1.2.1)

- **Zero HMG-API dependency**: Installs and runs as a pure standalone NEMESIS package (`auto.pass`) via NEMESIS `[service.0]` (`boot`, `mode=background`). Works on both NEMESIS-only head units and head units with HMG-API installed (`depends="!hmgapi.auto-pass"` prevents duplicate install).
- **Official Binder APIs only (no `input tap`)**:
  - Primary: `com.hkmc.factory` (`IMicomFactoryService.hideConsentScreen()`) — broadcasts `com.mobis.intent.action.HIDE_CONSENT_SCREEN`, cleanly running `ConsentScreen.confirm()`, active profile confirmation, and dismissal even on UserProfile-enabled vehicles.
  - Verification & Fallback: `com.hkmc.micom.mode` (`IModeManager.isUserClickedAgree()`, `agreeUserLicense()`).
  - Dynamic runtime reflection (no hardcoded Binder transaction codes).
- **Fast boot & zero broadcast blocking**: Boot-time Dalvik daemon with PID/cmdline guard + auto-restart supervisor, `sys.boot.enabled_screen` readiness detection, and non-blocking `BootReceiver` (`<1ms` return on ordered `ACTION_ACC_STATUS_CHANGED`).
- **Rear camera / AVM protection**: Waits while rear camera, AVM, Rear View Keep-On, or reverse gear is active, and runs only after camera clears + settle delay.
- **Zero-clipping 1920×720 @ 240dpi UI**: Compact landscape settings & diagnostics app verified under the 90px Gen5W StatusBar (`420dp` usable height).
- **Diagnostics & Logs**: Rotating log at `/data/local/tmp/auto-pass.log` (max 256 KB + `.1`), settings at `/data/auto-pass/settings.json`.

## Build

```powershell
powershell -ExecutionPolicy Bypass -File scripts\build.ps1
```

Outputs in `dist/`:
- `auto-pass-1.2.0-nemesis-package.zip` — Standalone NEMESIS package (`auto.pass`)
- `auto-pass-1.2.0-nemesis.zip` — NEMESIS USB stick installer

---
**Author / Signature**: Digilog-ELM
