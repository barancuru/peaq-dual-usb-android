# RACERTECH diagnostic APK audit

The build stops before diagnostic repackaging and signing. The Debian APK toolchain changes the foreground-service type during an unmodified control rebuild. The vendor APK also exposes a frame-dump receiver outside the tracer's consent and payload controls. Both findings apply to version code 10, `ProjRotateTP_v1.26.1002`.

## Verified input inventory

The user confirmed the installed package and matching base and ABI APK digests on the SM-S926B, API 37. The six supplied APKs all declare `com.RacerTech.usbdisplay` and version code 10. Each passed `apksigner verify --min-sdk-version 32 --max-sdk-version 37 --verbose --print-certs` with APK Signature Scheme v3 and signer SHA-256 `6281e967859421141f56206f7e46bceff1922592dbf0e147f164b43d346e6db7`.

| Input | SHA-256 |
| --- | --- |
| `base.apk` | `392808c8f74a9e5ecda88562663f7e5560474155cb92f310626c4028e06f8e69` |
| `split_config.ar.apk` | `af7210d5f6eb449ed946ef5219983aff23719a92d9871dabda54e5bf22e1f45b` |
| `split_config.arm64_v8a.apk` | `9279645f19f56d14836e64bcc77e5dd4ebc4875fd021af5952722304277e9755` |
| `split_config.en.apk` | `7dff9e93381680316df0b1501347cdaee0cc14d2700950d698d082135326bfb3` |
| `split_config.tr.apk` | `4d6628b0ef6b305eb32791039d4e09ad4a3fd49c1b73a5afc9f181281ea83240` |
| `split_config.xxhdpi.apk` | `ce29a94ace1fe75e5f468f505960ba75a3fe82befd27504c1b66682ec37170fe` |

The base requires ABI and density splits, supplied by the ARM64 and xxhdpi APKs. The three other split IDs select language resources. The only vendor library is `lib/arm64-v8a/libjxenc1.0.so`, SHA-256 `62ce0998f25ee799e72a36521c50d7559b73bdcf20242bcad85f7d2b47995cab`. It is AArch64 with 16 KiB LOAD alignment and is stored at ZIP offset 16384.

## Unmodified rebuild

Debian PRoot provided Apktool `2.7.0+dfsg-7`, OpenJDK 21, `apksigner` package `35.0.2-1`, and AArch64 `aapt2` and `zipalign`. The `aapt2` executable is from Debian's `aapt` package `1:14~beta1-3`. The supplied inputs pass the installed `zipalign -c -p 4` check. That binary lacks the modern `-P 16` option. The library ZIP offset above was checked directly. [Android zipalign](https://developer.android.com/tools/zipalign)

A no-edit Apktool rebuild with the Debian `aapt2` produced the following decoded manifest difference for `jxService`. The tool also added `isSplitRequired=true` to the base and emitted compile SDK 33 metadata in place of SDK 36 metadata. No diagnostic package rename was applied.

```diff
-android:foregroundServiceType="0x40000020"
+android:foregroundServiceType="0x00000020"
```

The dropped `specialUse` bit matters because the vendor declares it for the USB handshake before MediaProjection is active. All six control APKs rebuilt. The base DEX and vendor encoder bytes matched the originals. The resource tables changed in the base, density and language APKs, so resource ID and split behavior still need verification. The target SDK value remains 36. Resume with a trusted toolchain that verifies a no-edit round trip against the original binary manifest and resource IDs, or a verified binary-manifest edit that preserves the typed flags and resource tables. Repeat this check for the full split set before any signing.

## Side-by-side collision audit

| Item | Diagnostic requirements |
| --- | --- |
| Package and splits | Use `org.peaq.research.racertrace` on the base and each selected split. Preserve split IDs, types, version code, SDK range and resources. Confirm the alternate ID is vacant on the phone before approval. |
| Components and JNI | Declared service, activity, provider and receiver class names inspected in the base are fully qualified. Preserve those and the existing DEX and JNI namespaces. |
| Providers | Allocate unique authorities for the FileProvider, Firebase initializer and AndroidX startup provider. Audit authority references before applying the mapping. Verify the proposed names against the phone's installed providers. |
| Permissions | Rename both the declaration and use of the app-owned `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` together. Preserve Android USB and MediaProjection permission flows and the foreground-service types. Privileged platform grants remain subject to Android policy. |
| DEX package dependencies | Observed USB and projection routing derives the recipient at runtime in reviewed paths. The original package also appears in a manifest visibility query and in vendor debug actions. Review these uses individually and preserve Java class names. A vendor-signer or original-package runtime requirement has not been established by the static audit. |

The vendor mirroring service dynamically registers an exported diagnostics receiver with no sender permission. Its handlers can arm dumps of projected frames independent of the v0.5 capture window. Renaming the package or adding authenticated Gadget loopback leaves that path available. Before approving a diagnostic build, agree on a narrowly scoped change that makes this vendor receiver private or disables its dump paths in the copy. Keep the original APK and the display transfer paths intact. [Android receiver registration](https://developer.android.com/reference/android/content/Context#RECEIVER_EXPORTED)

## Gadget and installation gate

The official `17.27.0` Android ARM64 Gadget archive SHA-256 is `342bdde5059e4198d6b56d9922e499c557754372d1aff384e16be6c995fbf817`. Its ELF is AArch64 with 16 KiB LOAD alignment. The collector environment currently lacks the matching Python binding. Require a matching local client, authenticated `127.0.0.1` only, no port forwarding, and `on_load: resume`. A separately approved launch with the panel detached is required to validate startup, authentication and ART hook readiness. [Frida Gadget](https://frida.re/docs/gadget/)

No diagnostic APK, signing key, or capture was created. Unsigned control outputs stay outside Git and are unsuitable for installation. After both blockers are resolved, review the actual manifest and DEX diff, diagnostic signer, ZIP and ELF alignment, and final SHA-256 inventory. Request separate approval to install the verified split set in one transaction, with the original still installed. For rollback, stop projection and the diagnostic copy, detach the panel, clear the diagnostic USB default if needed, then reopen the original and reconnect one panel. Removal of the diagnostic copy requires separate approval.

All six Python offline tests, the JavaScript observer smoke test and collector byte-compilation passed.
