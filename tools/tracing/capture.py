"""Explicitly start and stop a bounded trace from a localhost Gadget session."""
import argparse
from getpass import getpass
import json
import os
from pathlib import Path
import sys
import time

REPOSITORY = Path(__file__).resolve().parents[2]


def private_output(path: Path) -> Path:
    output = path.resolve()
    if output.is_relative_to(REPOSITORY) or output.suffix != ".json":
        raise ValueError("choose a .json output outside the repository")
    if output.parent.stat().st_mode & 0o077:
        raise ValueError("output directory must be private (mode 0700)")
    if output.exists():
        raise ValueError("output already exists")
    return output


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("metadata", "control", "test-image"))
    parser.add_argument("output", type=Path)
    parser.add_argument("--script", type=Path, required=True, help="compiled Frida script")
    parser.add_argument("--port", type=int, default=27042)
    args = parser.parse_args()
    try:
        output = private_output(args.output)
    except (ValueError, OSError) as error:
        parser.error(str(error))

    import frida

    token = getpass("Local Gadget token: ")
    if not token:
        parser.error("a Gadget authentication token is required")
    device = frida.get_device_manager().add_remote_device(
        f"127.0.0.1:{args.port}", token=token
    )
    session = device.attach("Gadget")
    try:
        code = args.script.read_text(encoding="utf-8")
        script = session.create_script(code)
        script.load()
        api = script.exports_sync
        if not api.status()["ready"]:
            parser.error("hooks unavailable; open the diagnostic app and check Gadget")
        print("Capture limit is 15 seconds. Keep the original app closed.")
        if args.mode == "test-image":
            print("Show only your prepared test image. Keep notifications and other content off-screen.")
        if input("Type START to arm or press Enter to cancel: ") != "START":
            return
        api.start(args.mode)
        if args.mode == "metadata":
            print("Metadata window active. Complete the mirroring action in the diagnostic app now.")
        try:
            input("Capturing. Press Enter to stop (Ctrl-C discards): ")
        except (KeyboardInterrupt, EOFError):
            return
        for attempt in range(20):
            try:
                capture = api.stop()
                break
            except frida.RPCException as error:
                if "transfer still in flight" not in str(error) or attempt == 19:
                    raise
                time.sleep(0.1)
        if capture is None:
            parser.error("capture did not finish")
        if args.mode == "metadata" and (
            capture["mode"] != "metadata" or capture["bytes"] != 0
            or any({"hex", "buffer", "payload_requested"}.intersection(record)
                   for record in capture["records"])
        ):
            parser.error("discarded metadata capture with unexpected payload data")
        flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL
        with os.fdopen(os.open(output, flags, 0o600), "w", encoding="utf-8") as stream:
            json.dump(capture, stream, indent=2)
            stream.write("\n")
        print(f"Saved {len(capture['records'])} records. Stop reason: {capture['reason']}")
        if not capture["records"]:
            print("No reviewed transfer records. Check overload counters and observer errors.", file=sys.stderr)
        if capture["reason"] != "user-stop":
            print("Treat this capture as incomplete.", file=sys.stderr)

    finally:
        session.detach()


if __name__ == "__main__":
    main()
