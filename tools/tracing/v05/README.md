# v0.5 on-device observer scripts

Frida scripts used during v0.5 on-device tracing of the vendor app (loaded only into the user diagnostic copy).

- observer.js: armed capture of metadata/control/test-image records with hard record, byte and time limits
- read-only.js: read-only probe
- stack-probe.js: call-stack probe
- collect.py: host-side collector over a Frida Gadget remote (token read from the build directory, not embedded)

observer.context.js from the same run is tools/tracing/usb_trace.js. Built *.bundle.js files, vendor APKs, repackaged controls and decompiled smali stay outside Git.
