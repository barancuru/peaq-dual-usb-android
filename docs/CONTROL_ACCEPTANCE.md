# Android 17 control acceptance

**GO for a manually approved, detached-panel installation and startup test.** Runtime acceptance is pending. Use the six existing signed controls. This stage includes neither Frida nor hardware testing.

## Verified input set

All six declare `org.peaq.research.racertrace`, version code 10. The base declares version name `ProjRotateTP_v1.26.1002`, min SDK 32, and target SDK 36. All six passed v3 signature verification across API 32–37 under the same signer, SHA-256 `7c3c9f203761990d31640ae9158c016e4155a386d020c83c2e36a343475727b2`.

| File | Split ID | SHA-256 |
| --- | --- | --- |
| `base.candidate.apk` | Base | `c55ddefc67d6f56a0eb1404b289cb83609302388777dc671b0c02d24bfa491f8` |
| `split_config.ar.candidate.apk` | `config.ar` | `4fa19f0e4e7e7f439244ac7b8a9b9746cf205891483a10c837444ea6ea7415bf` |
| `split_config.arm64_v8a.candidate.apk` | `config.arm64_v8a` | `4ad10c97ba7bd651f3c52a8cc61b350a51729762198c81417718da9df4053460` |
| `split_config.en.candidate.apk` | `config.en` | `2d3222dd4c7807d380e46f038fc3635c4a06f6c2cfd8a086a0c32788361317b3` |
| `split_config.tr.candidate.apk` | `config.tr` | `45ded0a2350a4fb20e68c0abb00c5d0a71e2067d3d1ff7ebf183fe9cb542be5f` |
| `split_config.xxhdpi.candidate.apk` | `config.xxhdpi` | `6f60babe6c528e50d9b98b003411b96d5dd1e9d94d462c4a24508ffc3eb6f866` |

### Read-only comparison

| Area | Original versus control |
| --- | --- |
| Manifest | Six base strings changed. They are the root package, three authorities, and the declaration and use of the app-owned signature permission. Each split changes only the root package. The split IDs, required ABI and density types, typed service flags including `0x40000020`, and component classes match. |
| DEX | The only changed byte outside the checksum and SHA-1 header is at `0x10449b`. Disassembly maps it to the frame-dump registration flag changing from exported to app-private. Both header integrity fields match the patched DEX. |
| Resources | Resource table hashes match. The compiled namespace remains `com.RacerTech.usbdisplay`, numeric package ID `0x7f`. |
| Native library | The only library is the original AArch64 encoder. Its hash matches and the signed APK stores it at ZIP data offset `16384`. All six also passed `zipalign -c -p 4`. The exact 16 KiB result comes from the ZIP local header. [ZIP alignment](https://developer.android.com/tools/zipalign) |
| Device registry | Wireless ADB reported API 37, ARM64, 4096-byte pages, and six original APK paths for the active user. Package Manager returned no candidate package, provider authority or permission match. |

### Resource namespace risk

Numeric references resolve through the loaded asset group and resource ID. Name-based lookup compares the requested namespace to the name in the resource table. The inspected DEX includes fallback paths that pass `Context.getPackageName()` to `Resources.getIdentifier()`. Those lookups can return zero under the renamed package even when the resource exists in the old namespace. A lookup that obtains the namespace through `getResourcePackageName(id)` can still use the table name. The specific Samsung startup paths remain untested. Observe the rendered UI and provider initialization, and inspect the crash buffer for resource errors. Successful startup covers the paths exercised in that trial. [AOSP AssetManager2](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/libs/androidfw/AssetManager2.cpp#1443)

## Manual steps after explicit approval

Use native Termux and the phone's wireless debugging target. Keep both panels physically disconnected, leave the original installed, and decline prompts for MediaProjection, accessibility, USB or other optional permissions. Use the same shell for each block. Stop before going to the next block if its expected results differ.

### 1. Verify the target and input set

```bash
read -r -p 'Wireless ADB target (IP:PORT): ' target
read -r -p 'Absolute path to private signed control directory: ' controls
cd -- "$controls" || exit 1
device() { adb -s "$target" "$@"; }
pkg=org.peaq.research.racertrace
original=com.RacerTech.usbdisplay
user_id=$(device shell am get-current-user | tr -d '\r')
apks=(base.candidate.apk split_config.ar.candidate.apk
      split_config.arm64_v8a.candidate.apk split_config.en.candidate.apk
      split_config.tr.candidate.apk split_config.xxhdpi.candidate.apk)

device get-state
device shell getprop ro.build.version.sdk
device shell getprop ro.product.cpu.abilist
device shell pm path --user "$user_id" "$original"
sha256sum -- "${apks[@]}"
for scope in packages providers permissions; do
  registry=$(device shell dumpsys package "$scope") || exit 1
  test -n "$registry" || exit 1
  if printf '%s\n' "$registry" | rg -i 'org\.peaq\.research\.racertrace'; then
    printf 'Candidate namespace already present in %s. Stop.\n' "$scope"
    exit 1
  fi
done
```

Expect API 37, ARM64, six original paths, and all hashes matching the inventory. The three candidate authorities end in `.fileProvider`, `.firebaseinitprovider`, and `.androidx-startup`. The candidate signature permission ends in `.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.

### 2. Install once and verify registration

```bash
device install-multiple --user "$user_id" "${apks[@]}"
device shell pm path --user "$user_id" "$pkg"
device shell dumpsys package "$pkg" |
  rg -i 'versionCode=|versionName=|splits=|primaryCpuAbi=|fileProvider|firebaseinitprovider|androidx-startup|DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'
device shell pm path --user "$user_id" "$original"
```

Expect `Success`, six candidate paths, five expected split IDs, version code 10, and ARM64 as the native ABI. Confirm all candidate authorities and the permission, and six original paths. Stop on an installation or registration discrepancy. Use default verification. If installation fails, check whether the candidate exists before taking rollback action. [ADB split installation](https://developer.android.com/tools/adb#installapp)

### 3. Launch and inspect startup

```bash
umask 077
trial=$(mktemp -d "$controls/acceptance-run.XXXXXX")
since=$(device shell "date '+%m-%d %H:%M:%S.000'" | tr -d '\r')
device shell am start -W --user "$user_id" \
  -n "$pkg/com.racertech.usbdisp.MainActivity"
device shell dumpsys activity providers "$pkg" >"$trial/providers.txt"
device logcat -d -b crash -T "$since" >"$trial/crash.txt"
pid=$(device shell pidof "$pkg" | tr -d '\r')
if [[ "$pid" =~ ^[0-9]+$ ]]; then
  device logcat -d --pid="$pid" -T "$since" >"$trial/startup.txt"
fi
rg -ni 'FATAL EXCEPTION|SecurityException|Resources.*NotFoundException|InflateException|Unable to (get provider|start activity)|UnsatisfiedLinkError|Fatal signal|denied' "$trial"
```

Expect `Status: ok`, a live process, and the candidate activity rendered with its normal layout and strings. Check the candidate provider records. A missing provider in an OEM-filtered dump is inconclusive. Correlate with Package Manager registration and startup logs. Stop on a candidate crash, broken resources, provider initialization failure, unexpected permission demand, or unexplained candidate SecurityException. Leave logs private. Avoid direct shell queries to private provider URIs.

### 4. Inspect receiver isolation without triggering captures

```bash
device shell dumpsys activity broadcasts "$pkg" >"$trial/receivers.txt"
rg -ni 'exported=|dump_raw|dump_compress' "$trial/receivers.txt"
```

Review only records attributable to the candidate process. If a candidate frame-dump registration is visible, require an explicit non-exported flag and stop if it is exported. The mirroring service registers that receiver, so it may be absent at detached startup. Record absence or omitted flags as **runtime isolation deferred**. The reviewed DEX diff provides static evidence for this stage. Keep the mirroring service idle and avoid frame-dump broadcasts. [Android receiver flags](https://developer.android.com/reference/android/content/Context#RECEIVER_NOT_EXPORTED)

### 5. Roll back the candidate only

Keep the panels detached and close the candidate UI. If rollback is approved, stop only the candidate. The uninstall command removes the candidate for the tested user and discards its data. Run it only with explicit removal approval.

```bash
device shell am force-stop --user "$user_id" org.peaq.research.racertrace
device shell pm uninstall --user "$user_id" org.peaq.research.racertrace
device shell pm path --user "$user_id" org.peaq.research.racertrace
device shell pm path --user "$user_id" com.RacerTech.usbdisplay
```

Expect no candidate path for that user after removal, and six original paths. If removal is deferred, leave the candidate stopped. If Android later routes a panel to the candidate, clear its USB default in Settings. Review the startup result and any deferred isolation checks before planning the separate Frida stage.
