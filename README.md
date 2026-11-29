# PEAQ Dual USB Android

A Samsung phone drives two cheap USB-C portable monitors as two independent DeX desktops, with no vendor app and no PC. The panels speak a proprietary JPEG-tile protocol over USB bulk transfers; this repository holds the reverse-engineered protocol notes, an on-phone encoder and the helper that creates the DeX displays.

This is a personal research project shared as-is. It is not affiliated with PEAQ or RACERTECH. No vendor code, firmware or vendor quantisation tables are included. Released under the [MIT License](LICENSE); third-party notices are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

The story of the project, with measurements: [Two USB monitors, one phone](https://barancuru.com.tr/two-usb-monitors-one-phone-dex/).

This repository has two parts:

- **Display driver (`tools/pattern-sender`, v0.79).** The phone drives two RACERTECH USB DISP panels (`34C7:2114`) as two independent Samsung DeX desktops at 1920 × 1080. It uses its own JPEG tile encoder (GPU compute shader with CPU fallback), sparse updates, zero-copy capture (SurfaceTexture → GPU) and a thermal cap. Read [DeX desktop](docs/DEX-DESKTOP.md) for the design, measurements and known limits. Build and install with `tools/build-pattern-sender-linux.sh` and `tools/deploy-dex.sh`. The signing key and the video tables are private and are not in Git. CI compiles the driver and runs the tests that need no private file (`tools/test-pattern-sender.sh`).
- **Hardware and test environment.** Two PEAQ PMO-P150-FDB portable monitors (RACERTECH USB DISP controllers, `34C7:2114`), Samsung Galaxy S24+ (SM-S926B), Android 17, One UI 9.0.
- **Build boundary.** The display driver is published as research source code, not as a turnkey end-user release. Building a working APK needs separately supplied protocol tables and local signing credentials. CI verifies compilation and the tests that need no private file.
- **Third-party code.** The integer DCT follows libjpeg's `jfdctint`; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
- **Diagnostics app (`app/`, v0.3).** The read-only USB diagnostics below. CI builds this APK.

## Diagnostics app (v0.3)

Read-only USB diagnostics for two RACERTECH USB DISP controllers (`34C7:2114`). The v0.2 simultaneous-claim test passed on a Samsung SM-S926B running Android 17. v0.3 retains that test and adds independent, attachment-scoped connections, hotplug handling and sanitized text export.

## Run the diagnostics

1. Stop RACERTECH mirroring and connect the powered panels.
2. Launch **PEAQ Dual USB Diagnostic** and check the USB inventory. Expect two distinct paths even when the serials match. The screen shows permission, session state and interface/endpoint metadata.
3. Tap **USB erişim izinlerini al** and approve the two prompts. Tap **Bağımsız arayüz erişimini test et** for short-lived, non-forced probes across the reported interfaces.
4. Tap **İki arayüzü aynı anda aç ve tut**. Expect both sessions to show `CLAIMED` and a simultaneous-claim PASS event. This diagnostic deliberately claims the first interface on each device as v0.2 did.
5. Unplug one panel and verify that the surviving claim stays open. Replug and verify the returning panel starts idle with a new session label. Grant permission if needed, then repeat the dual claim.
6. Tap **Bağlantıları kapat** before returning to the vendor app. Destroying the activity also releases claims, including during activity recreation.
7. Use the sanitized clipboard or file button to export a report. The export includes temporary panel labels, USB interface/endpoint metadata, API level and recent diagnostic events. The local inventory shows paths, device IDs and serials. Those fields, vendor-provided strings, raw descriptors, system logs and exception text are excluded from the export. The file button uses Android’s document picker.

The app only enumerates, requests USB permission, opens, reads cached descriptors, claims with `force=false`, releases and closes. A failed dual claim rolls back any claim acquired during that attempt. Attachment paths can change at reconnect. Session labels are temporary and do not identify left/right panel positions.

## Build and verify

Use JDK 17, Gradle 8.9 and Android SDK API 35 with the existing [Android debug APK workflow](.github/workflows/android-debug.yml), or run:

```sh
gradle --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The workflow uploads the debug APK from `app/build/outputs/apk/debug/app-debug.apk`. Local unit tests exercise permission denial, claim failure cleanup and detach isolation. See the [hardware regression checklist](docs/TESTING.md) for v0.3 device checks.

[APK analysis](docs/APK_ANALYSIS.md) traces the vendor app and ARM64 encoder. [Protocol research](docs/PROTOCOL_RESEARCH.md) defines the v0.4 gates for single-panel and dual-panel patterns. v0.3 performs no application-level USB control or bulk transfers and contains no proprietary RACERTECH binaries.
