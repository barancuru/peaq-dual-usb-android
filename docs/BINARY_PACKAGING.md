# RACERTECH binary packaging control

**GO for the offline packaging method. NO-GO for installation or tracing.** A binary AXML edit and a same-width DEX instruction edit yielded six signed packaging controls. These controls have no Gadget loader and have never run on Android.

## Methods compared

| Method | Measured result |
| --- | --- |
| Apktool resource decode and rebuild | Drops the base service's typed `specialUse` flag and changes the resource tables. Reject for this input. |
| Apktool `-r -s` control | Preserves the original binary manifests, resource tables, DEX and encoder payloads across all six APKs. Drops 45 non-signing entries from the base `META-INF` directory. Useful as a control for resource preservation. |
| Binary AXML edit, same-width DEX patch and entry copy | Preserves every resource table, the encoder, all shared entry compression methods and all non-signing payloads beyond the six manifests and the base DEX. Selected for the offline control. |

The selected edit appends string pool entries and retargets only reviewed typed string attributes. The base changes its package, three provider authorities and both references to its app-owned signature permission. Each split changes only its root package. The originals and all backups were preserved. The base service retains the typed `0x40000020` value, all components retain their class names, and the split IDs, types, version code and SDK metadata match. The original package visibility query was retained. The compiled resource tables still contain their original package namespace. Resource IDs and bytes are identical, while resource resolution with the new manifest ID and split set still needs an Android test.

The base DEX disassembly differs in one frame-dump registration instruction. The receiver changes from exported to app-private on API 37. Its filter, handler, registration and teardown remain present. The byte patch changes one instruction byte and refreshes the DEX header hashes. Normal USB and projection registrations and call paths are unchanged in the disassembly. This establishes a narrow static hardening option. Projection and rejection of external senders still need runtime validation. [Android receiver flags](https://developer.android.com/reference/android/content/Context#RECEIVER_NOT_EXPORTED)

## Collision and dependency audit

- The active phone user had six original APK paths. Read-only wireless Package Manager checks returned no entry for `org.peaq.research.racertrace` and no provider authority using its prefix. Repeat immediately before seeking installation approval.
- All three manifest providers are non-exported. The control maps their authorities to the candidate ID with suffixes `.fileProvider`, `.firebaseinitprovider` and `.androidx-startup`. The FileProvider retains URI grants. The inspected vendor DEX had no hard-coded FileProvider authority call site. Startup and provider behavior still need runtime checks.
- The base has four manifest receivers. The exported vendor boot receiver checks for the platform boot-completed action before obtaining the USB manager. The exported AndroidX profile installer receiver requires `android.permission.DUMP`. The measurement and transport receivers are non-exported. The frame-dump registration is dynamic and was audited separately.
- The observed version lookup and reviewed internal broadcast routing derive the package from the context. No vendor-signer dependency was established in the reviewed display paths. Platform privileged permissions, Firebase initialization and any external service or signer dependencies remain runtime questions. Stop if an original ID or signer requirement emerges.

## Verification and gate

All six signed controls pass API 32–37 signature verification under one local signer. The vendor stamp was removed and the local signer added its own signature metadata. The stored ARM64 encoder starts at a ZIP data offset divisible by 16384 after signing. This was computed from the local header and checked separately from ELF alignment. All six also pass the installed Debian `zipalign -c -p 4`. The Debian executable lacks `-P 16`. [Android ZIP alignment](https://developer.android.com/tools/zipalign)

Run `python3 tools/tracing/audit_apks.py ORIGINAL.apk REBUILT.apk` for typed manifest events and per-entry payload hashes, compression, data offsets and native ZIP alignment. The private output includes full JSON comparisons, an attribute-level diff, a disassembly diff, signature reports and the SHA-256 inventory for the signed controls and Apktool passthrough APKs. The experimental transformation and signing material stayed in private storage. A reusable build pipeline is pending the remaining fidelity checks.

Use the [Android 17 control acceptance runbook](CONTROL_ACCEPTANCE.md) for the signed controls. That stage requires approval for detached-panel installation and startup, and precedes Gadget integration and projection. No APK install, launch, uninstall, force-stop or USB transfer was performed.

If the vendor copy cannot pass those checks, use the existing PEAQ app as an independent harness. It already owns the Android permission flow and attachment-scoped connection lifecycle. Keep USB enumeration and claims in Java and test any new JNI boundary with synthetic buffers and dummy descriptors offline first. A separate harness would observe its own calls only. It cannot establish the vendor handshakes or first-frame bytes. Keep protocol writes behind the existing initialization and shutdown evidence gate. [Android USB host API](https://developer.android.com/develop/connectivity/usb/host)
