# USB video protocol and v0.4 plan

## Hardware evidence

The user verified v0.2 on a Samsung SM-S926B running Android 17. Android simultaneously opened and claimed both RACERTECH USB DISP devices (`34C7:2114`) with distinct device names despite both reporting serial `888888888`. Previous USB inspection identified a class 255 interface and bulk OUT endpoint 1 with a 512-byte max packet on at least one controller. The RACERTECH app mirrored to one panel. Android DisplayManager showed only the internal display in the reported output.

The claim test establishes access to both controllers. It leaves initialization, device responses and frame transport untested. [Static analysis](APK_ANALYSIS.md) traces the APK and native encoder paths.

## v0.4 validation gates

1. **Collect known-good traces or obtain vendor protocol documentation.** Capture the working vendor driver on an isolated test machine with USBPcap or a hardware analyzer. Limit captures to the selected device and generated content. Record cold start, a flat-color frame, a two-color checkerboard, a single changed region, idle, stop and reconnect. Repeat for each panel independently. Record the driver version and descriptor topology. If only Windows traces are available, establish that the relevant wire format matches the Android implementation before adopting it. Keep captures outside Git and share only derived, sanitized findings.
2. **Validate the startup and shutdown state machine.** Correlate each control transfer with the static call sites and capture its direction, recipient, request, value/index, payload shape, response size, ordering and timing. Establish status checks, mode negotiation, any required tables, safe stop and what happens after reset or replug. Require corroboration from vendor docs or repeatable known-good traces. Exclude ISP, firmware and unexplained writes. Keep variant-specific settings tied to a confirmed controller/interface.
3. **Build and verify the encoder and packet writer offline.** Decode known-good bulk sequences into logical records. Determine block coordinates, channel order and stride, pixel formats and coding modes, header fields, end markers, padding, sequence values and boundaries. Distinguish USB max packet size from limits on a single host transfer. Build a clean implementation and golden tests from validated protocol data, with malformed-record, partial-write, disconnect and timeout cases. Keep hardware send code disabled until the init and first-frame output match the evidence.
4. **Send one static pattern on an explicitly selected attachment after gates 1–3 pass.** Start with one connected panel and a known-supported mode. Route an original two-color checkerboard to its live `deviceName`; verify color, orientation and edges. Confirm safe stop and replug. On the first unexplained response, short transfer that cannot be safely resumed, timeout or visible corruption, abort and investigate the trace before retrying. Repeat on the other panel independently.
5. **Send two different patterns only after each panel passes alone.** Give each attachment its own encoder state, frame counters, validated endpoints, queue and cancellation. With both connected, explicitly identify the panels and send different patterns. Swap patterns, unplug either panel, and verify that the other retains its pattern. Reconnect and require re-selection for the new attachment. Measure shared bus throughput before adding live sources.

## Phone-only evidence collection

See the [Android tracing feasibility report and installation gate](ONDEVICE_TRACING.md) for a conditional workflow using a separate diagnostic copy. The static encoder fixtures remain the current test basis.

## Separate display-system research

Two app-owned image sources can exercise independent USB streams. MediaProjection captures content into an Android virtual display surface. Registering a physical external display for Samsung DeX requires separate platform and hardware investigation with evidence from Samsung and Android display routing. Keep DeX outside v0.4.
