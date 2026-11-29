# Hardware regression checklist

The simultaneous v0.2 claim passed on SM-S926B / Android 17 as reported by the user. The checks below are the v0.3 on-device acceptance cases.

| Scenario | Expected result |
| --- | --- |
| Start with zero, one and two target devices | Inventory shows live counts. The dual claim requires exactly two. Unrelated USB devices are omitted. |
| Deny one request, grant the other, then retry | Each prompt applies to its own attachment. Retrying prompts for missing permission. |
| Unplug during a permission prompt | The departed attachment and its pending request are cleared. A stale callback cannot advance or relabel a newer request. |
| Probe and hold both panels | Each target opens and claims non-forcibly. Probes release their claims. The dual test holds both claims until release, detach or activity destruction. |
| Force a claim failure on the second device | The first claim closes and the second reports failure. Both can be retried after resolving contention. |
| Detach either panel during a successful dual claim | The other panel stays claimed. Replug creates an idle session with a new label, even if Android reuses the path. |
| Explicit release, rotate with claims held, then reopen | Interfaces can be reclaimed. No held connection survives teardown. |
| Copy and save a report after a detach or failure | Both exports include diagnostic metadata and events. Paths, serials, device IDs, product strings, exception details, and raw logs are absent. |

## Build results

- A GitHub Actions run passed the three USB session unit tests, Android lint and debug APK assembly.
- APK inspection found no native libraries or nested APKs. Its DEX references to `UsbDeviceConnection` methods were limited to `claimInterface`, `getRawDescriptors`, `releaseInterface` and `close`.
- See the reported on-device results below.

## v0.4 hardware acceptance and offline checks

The user reports that a Samsung SM-S926B on Android API 37 detected two RACERTECH `34C7:2114` attachments. Both received permission, passed independent open/claim/release, passed simultaneous dual claim, and released and closed successfully. Each exposed one bulk OUT endpoint `0x01`, type 2, with a 512-byte max packet. The remaining v0.3 checklist scenarios have no results in that report.

Run the standalone golden tests from the repository root.

```sh
python3 -m unittest discover -s offline -v
```

The tests use hand-derived encoder headers and original payloads. They accept one complete logical buffer at a time. For fragmented local input, allocate an `OfflineSession` per attachment instance, append chunks by externally established boundaries, and finish once per buffer. Discard buffered data on detach and allocate a new session on reattach, even if Android reuses the path. The cap is caller-selected. No code in `offline/` imports Android or opens USB.

### Single-panel checkerboard

Generate a PPM locally using preview dimensions, for example:

```sh
python3 -m offline.checkerboard /tmp/peaq-checkerboard.ppm --width 320 --height 240 --tile 16
```

Use the mode dimensions validated by the vendor evidence for a future panel run. The upper-left tile is white. The expected result is a stationary black-and-white grid with correct orientation and no clipped or repeated edges. This experiment currently produces source pixels only.

The next hardware gate is corroboration of the initialization and shutdown sequence and the first complete frame against vendor documentation or reproducible known-good traces for this controller. Include a single attached panel, a cold start, first frame, idle, stop and reconnect. Reconcile the extra byte in the bulk write and verify mode, table data, record boundaries and completion. Only after this gate passes should the single-panel experiment acquire a hardware sender. Identify the live attachment explicitly, abort on unexplained responses or corruption, and verify release and replug before repeating on the other panel. Samsung DeX registration remains a separate research task.
