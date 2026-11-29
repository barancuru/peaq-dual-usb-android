import json
import os
import select
import sys
import time
from pathlib import Path

import frida

build, run = map(Path, sys.argv[1:])
endpoint = "127.0.0.1:27042"
manager = frida.get_device_manager()
remote = manager.add_remote_device(endpoint, token=(build / "gadget-token").read_text().strip())
session = remote.attach("Gadget")
script = None
try:
    script = session.create_script((build / "agent.bundle.js").read_text())
    script.load()
    api = script.exports_sync
    if api.status() != {"ready": True, "state": "idle"}:
        raise RuntimeError("observer not ready and idle")
    print("READY (metadata, disarmed)", flush=True)
    if sys.stdin.readline().strip() != "START":
        raise SystemExit("Cancelled before capture.")
    api.start("metadata")
    print("ACTIVE", flush=True)
    readable, _, _ = select.select([sys.stdin], [], [], 15)
    if readable and sys.stdin.readline().strip() != "STOP":
        raise SystemExit("Abandoned capture.")
    deadline = time.monotonic() + 3
    while True:
        try:
            capture = api.stop()
            break
        except frida.RPCException as error:
            if "transfer still in flight" not in str(error) or time.monotonic() >= deadline:
                raise
            time.sleep(.1)
    if capture is None:
        raise RuntimeError("observer returned no capture")
    if capture["mode"] != "metadata" or capture["bytes"] != 0:
        raise RuntimeError("observer returned a non-metadata result")
    if any({"hex", "buffer", "payload_requested"} & row.keys() for row in capture["records"]):
        raise RuntimeError("observer returned unexpected payload fields")
    flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL
    with os.fdopen(os.open(run / "metadata.json", flags, 0o600), "w") as output:
        json.dump(capture, output, indent=2)
        output.write("\n")
    incomplete = (capture["reason"] != "user-stop" or capture["pending"] != 0
                  or any("result" not in row or "exit_ms" not in row for row in capture["records"]))
    print(f'SAVED {len(capture["records"])} records, empty={not capture["records"]}, '
          f'incomplete={incomplete}, reason={capture["reason"]}', flush=True)
finally:
    try:
        if script is not None:
            script.unload()
    finally:
        session.detach()
        manager.remove_remote_device(endpoint)
