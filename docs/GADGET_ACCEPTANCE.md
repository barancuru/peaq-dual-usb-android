# Android 17 Gadget update acceptance

**GO for a separately approved installation and detached-panel startup test.** The six signed update APKs passed offline verification. The installed control passed its initial render test per the user. Runtime Gadget authentication, socket binding and ART readiness remain pending.

## Signed build

Package `org.peaq.research.racertrace`, version code 10, uses the original diagnostic signer. All six files passed APK Signature Scheme v3 verification across API 32–37. Signer certificate SHA-256 is `7c3c9f203761990d31640ae9158c016e4155a386d020c83c2e36a343475727b2`.

| File | SHA-256 |
| --- | --- |
| `base.gadget.apk` | `909204f5597df2ccd6dad4a815b669448aeac5d35e5b7273ca83427c7e863efc` |
| `split_config.ar.gadget.apk` | `4fa19f0e4e7e7f439244ac7b8a9b9746cf205891483a10c837444ea6ea7415bf` |
| `split_config.arm64_v8a.gadget.apk` | `c4b530646fdb5dea98427b6ea14610417f24071c4c2e0c2a26dd6249b7656fbf` |
| `split_config.en.gadget.apk` | `2d3222dd4c7807d380e46f038fc3635c4a06f6c2cfd8a086a0c32788361317b3` |
| `split_config.tr.gadget.apk` | `45ded0a2350a4fb20e68c0abb00c5d0a71e2067d3d1ff7ebf183fe9cb542be5f` |
| `split_config.xxhdpi.gadget.apk` | `6f60babe6c528e50d9b98b003411b96d5dd1e9d94d462c4a24508ffc3eb6f866` |

The language and density files are exact copies of the signed controls. The base and ARM64 split were re-signed with the existing diagnostic key. All manifests, resources and existing native encoder bytes match the controls. The DEX contains a loader call after the activity's superclass `onCreate` and one helper. Comparison against an unmodified smali round trip across 1,936 classes confirmed the loader was the only semantic difference observed. Smali normalizes some explicit default static initializers during either round trip. The frame-dump receiver's app-private instruction is preserved.

The original AArch64 encoder and Frida Gadget 17.27.0 both have 16 KiB ELF LOAD alignment. All six pass `zipalign -c -p 4`. The ARM64 split has these stored entries and independently verified 16 KiB ZIP data offsets.

| Entry under `lib/arm64-v8a/` | ZIP data offset |
| --- | ---: |
| `libjxenc1.0.so` | 16384 |
| `libgadget.so` | 606208 |
| `libgadget.config.so` | 40042496 |

Gadget ELF SHA-256 is `3e51b1499b6a27bd8fa6e07242edae8e496e5d303afcb3539c9b6490d523a927`. The exact 17.27.0 Debian AArch64 Python binding imported successfully, enumerated local processes, and identified the library as `frida-gadget`, version 17.27.0, architecture `arm64`. The observer compiled with the existing pinned Node toolchain. Six Python tests and the JavaScript observer smoke test passed.

The APK keeps `extractNativeLibs=false`. Frida's Android APK asset loader supports loading the adjacent config from the same split. The packaged configuration uses listen mode, IPv4 `127.0.0.1:27042`, `on_load: resume`, and a fresh 32-byte random token. There is no bundled agent or automatic capture. The separate observer starts idle and requires an explicit start RPC. Treat the APK set as sensitive because the token is embedded and recoverable by anyone who can read the ABI split. Device behavior if the config fails to load is a stop condition. [Frida Gadget configuration](https://frida.re/docs/gadget/) · [Frida 17.27.0 source](https://github.com/frida/frida-core/blob/17.27.0/lib/gadget/gadget.vala)

## Manual steps after approval

Use native Termux for wireless ADB. Keep both panels physically detached and leave projection and accessibility off. Verify that the original and diagnostic control still each have six package paths, and verify the update checksums inside the private APK directory. Use the exact saved controls for rollback.

```bash
read -r -p 'Wireless ADB target (IP:PORT): ' target
read -r -p 'Absolute path to the private Gadget build directory: ' build
device() { adb -s "$target" "$@"; }
pkg=org.peaq.research.racertrace
user_id=$(device shell am get-current-user | tr -d '\r')
device shell pm path --user "$user_id" com.RacerTech.usbdisplay
device shell pm path --user "$user_id" "$pkg"
(cd "$build/apks" && sha256sum -c ../sha256-inventory.txt)
device forward --list
```

Expect both package lists, six checksum matches and no Gadget port forwarding. Confirm the signer and artifact inventory from this report. Stop if the previous control is missing, another listener owns port 27042, or the phone differs from the verified target.

After explicit installation approval, update all six in one transaction. The version code intentionally stays at 10 so the same-signer rollback can use the preserved version-10 controls.

```bash
device install-multiple -r --user "$user_id" \
  "$build/apks/base.gadget.apk" "$build/apks/split_config.ar.gadget.apk" \
  "$build/apks/split_config.arm64_v8a.gadget.apk" "$build/apks/split_config.en.gadget.apk" \
  "$build/apks/split_config.tr.gadget.apk" "$build/apks/split_config.xxhdpi.gadget.apk"
device shell pm path --user "$user_id" "$pkg"
device shell pm path --user "$user_id" com.RacerTech.usbdisplay
```

Expect success and six paths for each app. Stop on signing, policy, split, or installation failure. Use the normal platform verification path.

After separate launch approval, keep the panels detached. Use the startup, provider and crash checks in the [control runbook](CONTROL_ACCEPTANCE.md#3-launch-and-inspect-startup). Expect a rendered activity, no crash or unexpected permission prompt, and no loader error. Verify the listener binds only to `127.0.0.1:27042`, for example with `device shell ss -ltn` if the phone exposes the socket table. A wildcard or non-loopback binding is a failure. If the binding cannot be confirmed, record the check as incomplete before advancing.

From Debian PRoot on the same phone, run the following after the detached startup. It checks anonymous and incorrect-token rejection, then uses the private token to load the agent and query readiness only. It never calls the start RPC. Keep the private build path in the `build` variable in this shell.

```bash
"$build/client/bin/python" - "$build" <<'PY'
from pathlib import Path
import sys
import frida

root = Path(sys.argv[1])
endpoint = "127.0.0.1:27042"
token = (root / "gadget-token").read_text().strip()
manager = frida.get_device_manager()
for options in ({}, {"token": "invalid-acceptance-token"}):
    try:
        probe = manager.add_remote_device(endpoint, **options)
        probe.enumerate_processes()
    except (frida.PermissionDeniedError, frida.ProtocolError, frida.TransportError,
            frida.InvalidArgumentError) as error:
        if not any(word in str(error).lower() for word in ("authenticat", "token", "permission denied")):
            raise SystemExit(f"FAIL: unexpected rejection ({type(error).__name__})") from None
        print("Rejected probe:", type(error).__name__)
    else:
        raise SystemExit("FAIL: an unauthenticated client was accepted")
    finally:
        try:
            manager.remove_remote_device(endpoint)
        except frida.InvalidArgumentError:
            pass

remote = manager.add_remote_device(endpoint, token=token)
session = remote.attach("Gadget")
try:
    agent = session.create_script((root / "agent.bundle.js").read_text())
    agent.load()
    state = agent.exports_sync.status()
    print(state)
    assert state == {"ready": True, "state": "idle"}, state
finally:
    session.detach()
    manager.remove_remote_device(endpoint)
PY
```

Expect both probes rejected, then an authenticated attach and idle hooks. A failed authenticated attach, an accessible unauthenticated listener, a non-idle observer, or an ART error blocks the next stage. Keep USB and projection inactive throughout.

## Candidate-only rollback

If authorized, stop only the diagnostic package and reinstall the exact signed controls in one replacement transaction. The original stays installed. Recheck the control hashes against the [control inventory](CONTROL_ACCEPTANCE.md#verified-input-set) before replacement.

```bash
control_dir=/data/data/com.termux/files/home/peaq-v05-signed-controls
device shell am force-stop --user "$user_id" org.peaq.research.racertrace
device install-multiple -r --user "$user_id" \
  "$control_dir/base.candidate.apk" "$control_dir/split_config.ar.candidate.apk" \
  "$control_dir/split_config.arm64_v8a.candidate.apk" "$control_dir/split_config.en.candidate.apk" \
  "$control_dir/split_config.tr.candidate.apk" "$control_dir/split_config.xxhdpi.candidate.apk"
device shell pm path --user "$user_id" org.peaq.research.racertrace
device shell pm path --user "$user_id" com.RacerTech.usbdisplay
```

Expect six paths for each app and no Gadget listener after stopping the process. If the replacement fails, leave the diagnostic package stopped and review the platform error. Uninstalling or clearing diagnostic data is a separate decision.
