# Current status: v0.20 research harness

Full-image, fine-quality live capture is physically verified at approximately 30 NEW frames/s per panel in a 10-second target-60 test. 60 new frames/s is NOT achieved. Source and encoder reached roughly 60 and 54 frames/s respectively; full-frame USB completion averaged 33 ms. One-panel isolation also measured ~30 fps, so shared dual traffic alone does not explain it. 64 KiB host submissions work correctly but did not increase the measured full-frame rate.

> 2026-11-28 (v0.50): vendor libjxenc analysis suggests the panel alternates two frame buffers, which explains the v0.20 failure below. A double-buffer-aware sparse mode exists behind `--ez sparse true` (off by default); see `docs/DEX-DESKTOP.md` §4. It is not physically validated yet.

The separate sparse-block experiment FAILED physically: it corrupted the green-marker region despite correct independent offline reconstruction. A known full target immediately restored the display, confirmed by the operator. FrameDelta is experimental and NOT connected to live streaming. Do not claim it is a working partial-update protocol.

Current controllers retain fine quantization. MirrorService explicitly sets matching tables per session. Old warm SenderActivity assets require original-profile initialization first. Default normal UI rate remains 5 fps; explicit fps=60 selects the timed parallel target and reports actual unique delivery rate. The app still needs current-session USB path selection from the development entry point; standalone selection/reconnection/production integration are unfinished.

Historical development notes follow.
# Independent Android panel tests

The test app tr.curu.peaqsender targets an explicitly selected current 34C7:2114 USB attachment. It has no network permission. It uses ordinary Android USB grants, claims without force, and releases/closes handles in finally. Assets, captured tables, APKs and signing keys remain outside Git. This is an experimental test harness, not a complete consumer driver.

## Physically verified behavior

On the already initialized attachment /dev/bus/usb/001/005, v0.2 sent an original encoded center-square image: 129,665 bytes in 32 bulk calls. The operator confirmed correct central output without an active vendor process or MediaProjection.

ProbeActivity then read the second attachment /dev/bus/usb/001/004. Its declared EDID size was 256 bytes; the 128-byte base block passed header/checksum validation and reported a first detailed timing of 1920×1080. A base-block 1920×1080 detailed timing was present. The extension block was not read. No EDID identity is persisted.

v0.4 rechecked the second attachment's EDID, sent the experimental minimal video setup described below, then sent the original center-square frame. All transfers completed; the operator confirmed center squares on both physical panels.

v0.5 sent an original right-square frame to /dev/bus/usb/001/004 only, without reinitializing. It returned 129,665 bytes in 32 calls and closed. The operator confirmed that one panel retained the centered square while the other showed the square at the right. This verifies separately addressed static images on both attachments. It does not establish two concurrent continuous streams or power-cycle initialization.

## Entry points and bounds

SenderActivity requires a target path extra. With no initialize extra it sends only bulk OUT 0x01. The default pattern is center; pattern=right chooses the separately hash-locked right frame. Unknown pattern values currently select center. Neither launch nor USB grant sends data: an explicit button action is required, once per activity instance. BulkWriter uses chunks up to 4096 bytes, 100 ms per call, a ten-second total budget, cancellation on destruction, and actual positive returned offsets. Zero, negative and impossible counts abort.

With initialize=true, only the center pattern is accepted. After claiming exactly interface 0, the sender reads and validates EDID again and requires preferred dimensions 1920×1080 plus a matching detailed timing. VideoSetup sends the known 138-byte DQT-shaped payload to vendor OUT 0x41/0x83 selectors 1, 2, 3; reads vendor IN 0xc1/0x40 status; sends little-endian 1920×1080 to 0x41/0x81; and reads status again. All indices are zero, values zero except table selectors, timeout 100 ms. Full OUT lengths are required. Status accepts one or two returned bytes with first byte zero, matching observation without inventing a missing byte. It aborts on any failure or cancellation. This is a minimal experimental subset of observed per-path ordering; it omits failed or unexplained vendor calls, reset, rotation, firmware and ISP operations. It is not yet a validated cold-start recipe.

ProbeActivity independently performs only vendor IN 0xc1/0x41 value 0 (two-byte size) and value 1 (128-byte base block). USB grant triggers that bounded read only; it never sends display output.

## Original images and private asset validation

Both frames are generated by offline/jpeg_codec.py from original 1920×1080 black images, using the supplied observed quantization/Huffman definitions. Each has 8,100 records and decodes exactly to its source. The extra experimental transport byte is 0x00; its general semantics remain unresolved.

- Center rectangle: [832,416,1088,672]. Transport SHA-256: 241d9854d73afe66e5c77bda818d0ab7f4ae8a4c8d9a7d7f44af0b66f0e9fbdd.
- Right rectangle: [1408,416,1664,672]. Transport SHA-256: 83e1abc1a17c5f21a2cb7d7bf6b8966b7d8777e9db16e889447f516eebbfd590.
- Video-table asset: 138 bytes, SHA-256 a2460869e9c72f2f36b34a2788d10eb02caf8828b6234923ccd074017ce3472d.

Lengths and hashes are checked before enabling sending. v0.5 APK SHA-256: ddad317bcf8bff0bda264000088b79ed2d62bbe50f1a05909f6f3c5b073dc5dc. Same signer certificate SHA-256: ac950f8aa7d8b12f0f76f427f6ed0b5f3683a4e9673e37e67b221e79bdf842c6.

## Validation and remaining work

BulkWriterTest covers exact chunks/offsets, partial writes, failures and cancellation. EdidProbeTest checks exact IN tuples, lengths, malformed headers/checksums and timing fields. VideoSetupTest checks request order/tuples, both observed status lengths, fail-stop at every step, cancellation and malformed table rejection. All pass; Android compilation and signature verification pass.

Attachment paths are session associations, not persistent physical identities; duplicate serials cannot distinguish the panels. Replug requires reselection and ordinary permission checks. Full power-cycle startup, continuous dual streams, real-time encoding, lifecycle/reconnection and DeX remain unverified.

## v0.7: concurrent bounded frame streams

DualActivity accepts explicit distinct first/second attachment paths and an allowlisted fps=2 (default, 24 frames/channel) or fps=10 (100 frames/channel). It requires retained ordinary permissions and already initialized devices. It verifies both original asset hashes, claims both interfaces without force, then starts independent ordered writers together. No controls or initialization are issued. Frames alternate in opposite order between channels, so physical outputs differ.

DualStreamRunner has a shared 15-second budget/cancellation, per-frame BulkWriter bounds, fail-stop across channels, and pacing from actual frame start to prevent catch-up bursts. Stop, activity backgrounding and destruction cancel the run. Workers finish before both connections close; no output begins on launch. Its regression test proves concurrent sink entry, independent opposite ordering, partial-write offsets, statistics, failure and cancellation.

The operator physically verified both rates without corruption or blackouts. At 2 fps, 24 frames per panel completed in 11,539 ms; each panel received 3,111,960 bytes / 768 calls, maximum frame transfer A=40 ms and B=37 ms. At 10 fps, 100 frames per panel completed in 9,978 ms; each received 12,966,500 bytes / 3,200 calls, maximum frame transfer A=22 ms and B=24 ms. Both handles closed after each run.

v0.7 APK SHA-256: 0d38b340fe1ed5822edccc22aa93a73166f4c3a24d6da47d10de217dbebcc899. These are cached simple-frame streaming results, not a live encoding or arbitrary content throughput benchmark. Real-time on-device encoding, screen capture, longer sustained operation, reconnection and power-cycle startup remain unverified.

## v0.8: original on-device encoding

DualActivity dynamic=true,fps=5 generates 40 new original full-HD RGB images per channel and encodes each on the phone. A white square moves right on A; a cyan/yellow square moves left on B. Off-grid square edges exercise non-constant DCT blocks. No phone-screen capture, recorded frame payload or vendor encoder executable is used.

TileEncoder is an original generic Java implementation taking caller-supplied DQT/DHT definitions. It produces baseline 4:4:4 32×8 JPEG tile scans, separate per-tile DC prediction, canonical Huffman codes, byte stuffing, column-major native headers, terminal flag and alignment padding. It appends the explicitly experimental zero transport byte. Each channel owns its encoder, working arrays and a 512-entry exact RGB tile cache. Full frames are newly scanned/assembled every time; only repeated tile entropy is reused. It rejects invalid geometry, malformed profiles, missing symbols, raw fallback, cancellation and encoded frames above the current 256 KiB test budget.

TileEncoderTest generates original RGB/frame pairs from caller-supplied private profile assets. Existing independent Python/Pillow decoding validates full grids: aligned monochrome exact, primary stripes max channel error 1, gradient max 5, off-grid edge localized max 20 with RMS 0.1002, dynamic white max 2/RMS 0.0471, dynamic color max 12/RMS at most 0.2785. Fixtures and profile arrays remain outside Git. The private 432-byte Huffman asset is hash-locked to 75acdf4dd6bc748d4835d6b231939c3cc9f1e4510d565abfd4df6495057dff3f. Generic runner tests also check fresh provider invocation and per-index/per-channel content.

On SM-S926B, both panels physically displayed the dynamic test correctly. Completed in 7,875 ms: A 40 frames / 5,251,368 bytes / 1,310 calls; B 40 / 5,330,600 / 1,318. Max draw+encode A=47 ms,B=43 ms; max draw+encode+USB frame A=66 ms,B=64 ms. New tile encodes A=206,B=217. Both handles closed. APK SHA-256: 9645231d8658e5536de510882510b15fcbbf6ea4a353ce135a8a0e5bbda48781, same signer.

These are simple-scene on-device results with tile caching, not arbitrary scene or live screen-capture performance claims. Live image-source integration, expanded frame-size testing, lifecycle/reconnection, full power-cycle initialization and production integration remain separate work. The primary v0.3 diagnostic app is unchanged and read-only.

## v0.10: consent-bound live mirror

CaptureActivity is now the launcher, with singleTask routing that preserves explicitly selected current-session attachment paths if Android's app-sharing picker relaunches MAIN without extras. SenderActivity remains an explicit separate test entry point. The current launcher requires session-selected USB paths; this is not yet a standalone device-selection UI.

MirrorService is private and uses a fresh normal Android MediaProjection grant, mediaProjection foreground service, registered onStop callback and one virtual display. It samples a fixed 1920×1080 RGBA ImageReader at up to 5 fps into a latest-only immutable snapshot slot. FramePixels validates buffer position, row/pixel strides and length. Workers encode each selected snapshot once under a shared encoder lock and send over the two independent USB connections, targeting 40 frames/channel at 2 fps for 20 seconds. No network/audio/file recording is implemented. Failure, user stop and projection revocation cancel both streams; USB handles, surface/display and projection close. Bounds: 5-second initial-image wait, 22-second worker budget, 25-second service watchdog, 8 MiB encoded frame cap. Native chunks/timeouts remain 4096 bytes/100 ms and unvalidated raw fallback still aborts. Stride and >2 MiB bulk bounds tests pass.

The first v0.9 live mirror physically reached both panels: 40 frames/channel, 6,225,960 bytes/channel, 1,522 calls/channel, 19,550 ms. Only 3 source captures occurred because the system chooser relaunched the old static MAIN SenderActivity. Do not interpret that run as 40 distinct captured updates. v0.10 fixes routing and is awaiting the new operator-consented animated-source test.

Operator reported correctly shaped but small/blurry text. Phone landscape width is 2340 versus the 1920 panel/capture width, so source downscaling can contribute. v0.10 reports actual captured-content dimensions and increases its report font for a controlled comparison; JPEG versus scaling contribution has not been isolated. APK SHA-256 132ec20e3f318648d10a41013409687e8ef59ae4acd924c1164044d16c6b92e8. Android integration follows https://developer.android.com/media/grow/media-projection .

## v0.12: native-pixel readability comparison

v0.10 single-app selection returned RESULT_CANCELED; that path is not validated. v0.11+ requests ordinary full-display consent using MediaProjectionConfig.createConfigForDefaultDisplay on API 34+. It does not bypass the system grant. A rejected grant re-enables Share for retry.

The v0.11 full-display animated source was physically verified on both panels, with 85 sampled source images, 40 transmitted frames/channel and 7,736,744 bytes / 1,908 calls per channel in 19,570 ms. Actual source dimensions were 2340×1080. Text remained small/blurry with correctly shaped characters; JPEG versus scaling contributions remain unisolated.

v0.12 compare=true changes only capture geometry/mapping for a bounded diagnostic: capture the native maximum-window bounds, fit the entire source on A, center-crop a 1920×1080 native area onto B. With this phone's landscape source, B omits 210 source pixels on each side and avoids resampling. Centered comparison letters remain visible. Quantization/Huffman tables are unchanged. Source-size changes cancel this test. Without compare=true, normal full-image mirror behavior remains unchanged.

FrameMapping tests verify exact crop/identity/padding, aspect bars and bilinear channel interpolation. FramePixels validates native surfaces up to 3840×2160. Compilation/signing/installation pass; physical comparison is pending. APK SHA-256 1e6af1f34ec295b4b13509b8677d90f14ef3c24872b6fa4ff12d126e310c2860.

## v0.13: quantization-only A/B test

The v0.12 fit/native crop test physically ran correctly, but the operator still reported soft text on both. Panel 1920×1080/60 Hz is an operator-reported display mode; it is separate from the tested source-update rates. Scaling alone has not explained the softness.

quality=true captures the native source and center-crops the SAME 1920×1080 area for both channels. A uses reviewed legacy quantization; B uses an original pair of DQT tables with every coefficient 4, via JpegProfiles.fineTables. Both use the supplied Huffman definitions. Before output it checks Full-HD EDID support and sends only the known table selectors/status controls. No resolution/refresh change is sent. In finally, B's legacy profile is restored and a matching baseline frame is resent within a one-second cleanup send budget. Compare DURING the 20-second test, since cleanup removes the quality difference. Partial table setup also triggers restoration; reported restoration failure requires reinitialization.

QualityEncoderTest draws original antialiased text and encodes with both profiles. Independent Pillow decoding measured legacy RMS 3.93–4.93/max 62 versus fine RMS 0.62–0.77/max 11, with frame sizes 10,369 versus 17,281 bytes. Coefficient 1 was rejected offline for exceeding the unvalidated raw-fallback threshold and is not used. Coefficient 4 is not lossless and arbitrary high-complexity content remains bounded/rejectable. Neither sharpness improvement on the physical controller nor general fine-profile scene compatibility is claimed until the pending hardware comparison.

Direct table-only and full initialization tuple/fail-stop tests pass; build/sign/install pass. v0.13 APK SHA-256 2123d50931a9608c596310fe6db74d92fa8b0f644ffdcf1c7692c66354d0278a.

## v0.14: fine full-image mode physically accepted on both panels

Normal CaptureActivity defaults to fine=true with full-image fit and no crop. MirrorService applies matching tables to BOTH connections at the start of every session (including legacy/comparison modes) after a Full-HD EDID check. Fine mode uses original coefficient-4 DQT and the supplied Huffman definitions, encoding a selected snapshot once for both streams. No resolution or refresh command is sent.

After a completed normal fine run, matching fine tables/last frames remain configured when USB/projection closes. Failure/cancellation after fine writes triggers legacy rollback plus a matching baseline resend, with bounded cleanup image preparation/send. A/B comparison mode still restores legacy after completion. This distinction prevents a successful normal run from reverting visual quality after the test.

v0.14 completed 40 frames/channel from 85 sampled source images in 19,596 ms. A: 10,041,896 bytes / 2,465 calls / max frame 105 ms. B: 10,041,768 bytes / 2,465 calls / max frame 79 ms. Both handles and projection closed; fine profiles were retained. Operator explicitly confirmed both panels had improved text clarity and the complete image fit. This verifies simple live UI content at the current 2 fps test rate, not 60 fps. Reported panel mode 1920×1080/60 Hz is separate from stream update rate.

Current hardware profile is FINE on both live attachments. Old SenderActivity legacy warm assets require explicit original-profile initialization before reuse; they do not detect a previous fine profile. Replug requires reselection and state initialization. Standalone device-selection UI, hotplug/cold startup, sustained higher rates, arbitrary complex/raw-tile scenes and production integration remain incomplete.

v0.14 APK SHA-256: 097752674945bd20f38313b4637e5de9929ea27a40acf85b9011a98015192106, same signer. Full-image fine mode physically passes; quality switching/table tuple, mapping, stride, partial-write, concurrency and original independent decode checks have passed in this development sequence.

## v0.15: live-rate plans with completed source identity accounting

Normal CaptureActivity defaults to 5 fps; explicit fps=2/5/10 selects bounded plans of 40 frames/20 s, 100/20 s or 100/10 s. Comparison modes default to 2 fps. Source copying is sampled twice as often as nominal delivery; the original animated UI invalidates around 60 Hz. Watchdog is nominal duration+8 s, and worker budget nominal+2 s. Full-image fine quality remains the normal default.

Each copied source image carries a monotonic identity. FrameDelivery counts it only after the final valid positive bulk submission finishes its entire frame, distinguishing new identities from repeats and excluding incomplete frames. Source identities refer to different sampled source images, not proof every pixel changed. Runner timings separate USB from provider/lock waits; actual encoder time is counted only when encoding a full snapshot. No pixel/image recording was added.

5 fps result: 100 distinct completed source images per channel, 19,927 ms. A 25,314,148 bytes/6,191 calls, USB avg/max 24/34 ms; B 25,313,636/6,191, 22/25 ms. Actual encoding 104 shared snapshots, avg/max 38/54 ms; 171 source copies. Operator physically confirmed smoother movement with good clarity and no glitches.

10 fps host result: 100 distinct completed source images per channel in 10,065 ms. A 25,290,212 bytes/6,183 calls, USB avg/max 20/24 ms; B 25,289,572/6,183, 25/37 ms. Actual encoding 109 snapshots, avg/max 35/50 ms; 155 source copies. No transfer failure, fine tables retained and resources closed. Physical motion/clarity confirmation pending at this note. Values are for this animated simple UI, not arbitrary scene or sustained/thermal benchmarks.

StreamPlanTest validates bounded plans and completed/repeated/incomplete source accounting; dual-provider/concurrency/partial-write/fail-stop regressions pass. APK SHA-256 ead41484ff0c8629e7928b663516d39b6d8e2c54c324d9e515a659b92f06931c, same signer. No full 60 fps or production-driver claim.

The operator subsequently physically confirmed the 10 fps run: both panels clear/correct with no stutter, blackouts or corruption. Short-run live fine 10 fps is accepted. Default remains 5 fps; sustained/thermal and arbitrary scene performance are unverified. No active streams/projection remain; both hardware profiles remain fine. Next performance work is encoding/USB overlap with a latest-only bounded frame handoff.



## v0.18 wide-transfer actual result: still 30 fps, visually accepted

With 64 KiB host groups, vsync-driven source and fast RGBA copying, v0.18 completed in 10,018 ms. A: 301 new frames, 30.0 fps, 76,352,941 bytes / 1,204 calls, USB avg/max 33/37 ms; B: 301, 30.0 fps, 76,355,885 bytes / 1,204, USB 33/36 ms. 538 encoded frames, encoding avg/max 18/44 ms; 604 copied source images. Each consumer skipped 237 encoded publications. Thus source copying was ~60/s and encoding ~54/s, but full-frame USB completion stayed ~30/s even after call count fell ~15×. The improvements were combined, so do not attribute their individual rate effects. Operator confirmed both images correct and clear. Fine profiles retained and resources closed.

## v0.19 single-panel isolation: also 30 fps

Added explicit solo=true only for target-60 fine mirror. LiveStreamRunner supports one actual USB writer when second sink is null; no fake second-panel sends/counts. MirrorService opens/configures only the first attachment and does not open B. Unit test verifies one-channel completion and zero B frames. Built/installed v0.19-single-panel-diagnosis (APK SHA-256 cd935594cc7976a60d59a0f290ef6fe55681ebbff53b804e29bb52a4d63b0a16).

The single-A run completed in 10,001 ms: A 301 frames / 30.1 fps / 73,770,413 bytes / 1,204 calls; USB avg/max 33/35 ms. 574 frames encoded (avg/max 17/41 ms); 602 source copies; 273 produced packets not delivered to A. B was not opened and retained its prior frame. Operator confirmed one panel moved correctly and the other stayed still. This means shared dual-panel contention alone does not explain the ~30 fps full-frame boundary; it is not proof of a hard physical-controller cap. Sysfs topology listed 1-1 and children 1-1.1/1-1.2, but devnum/speed reads were denied to adb shell. Negotiated bus speeds were not established and no root bypass was attempted.

## Sparse-update hypothesis tested and REJECTED for current hardware implementation

Rechecked verified ELF SHA-256 62ce0998f25ee799e72a36521c50d7559b73bdcf20242bcad85f7d2b47995cab. Read-only disassembly shows EncodeBlocks at 0x3f700–0x3f708 skips internal state 4, and get_bitstream at 0x3f83c–0x3f844 omits those entries; terminal bit is applied to the last emitted header at 0x3f874, not necessarily the last grid index. This supported testing an indexed sparse update, but did not prove all framing/cache/buffer-state requirements. ToggleScreen and UpdateFrameBufferBlock also manage multiple host-side buffers; exact relationship to wire state remains unresolved. No unknown flags, reset or firmware commands were sent.

Added EXPERIMENTAL FrameDelta to validate full mode-1 grids, compare header/payload by explicit index, omit unchanged records, terminate the last retained record, preserve opaque extra byte and rebuild alignment padding. Tests pass changed-index selection, unchanged suppression, sparse terminal/padding, skipped-generation comparison and malformed input rejection. Original DamagePattern has black background, static green top bar and a white 256×256 square. Move from x=96 to x=832 at y=416 changes 512 of 8100 tiles. Full packet=129,665 bytes; sparse=8,321. Independent existing decoder applies the sparse records to the old image and exactly reconstructs the complete target, including unchanged green marker. Synthetic fixtures remain private. This OFFLINE success is not hardware acceptance.

v0.20-sparse-block-probe APK SHA-256 32d521f7b76e7fcfc53f5b31e7411c11bcbca52ce5c27f6f0eafc850a4200182, same signer. Added separate explicit DeltaProbeActivity for target 001/005 only, no MediaProjection or recording, baseline/delta/full-recovery buttons. It validates retained USB grant, attachment identity, EDID Full-HD and known fine profile, claims without force and closes each one-shot handle. Other panel is not touched.

Baseline full packet sent 129,665 bytes / 2 calls / 22 ms; operator confirmed top green bar + left white square. Sparse packet then sent 8,321 bytes / 1 call / 1 ms. Operator reported the strip/other parts were corrupted. DO NOT integrate FrameDelta into live output or claim sparse hardware compatibility. Immediately sent full target recovery 129,665 bytes / 2 calls / 19 ms; operator explicitly confirmed correct green bar and ONLY center white square, old left square erased. No reset, unplug or firmware operation was needed. Inline FrameDelta warning added.

CURRENT STATE: v0.20 installed, DeltaProbeActivity after successful full recovery, no running worker/projection/capture. A=001/005 shows correct black/green-top/center-white original test image, B=001/004 retains last prior fine full-screen mirror frame. Both controller profiles remain FINE (all quantization coefficients 4). ADB <phone-ip>:<port> and temporary localhost SSH active. Raw warm legacy assets require explicit original-profile initialization. Stable full-image live output has been physically accepted at ~30 fps per panel; requested 60 unique fps NOT achieved. Next work is resolving native framing/cache/flag/buffer semantics for sparse updates or another complete-frame transport path; do not repeat the rejected sparse packet as production output. Standalone UI selection/hotplug/cold-start/sustained validation remain incomplete.

v0.31 workspace prototype: two independent Android app displays physically verified (Calculator/Chrome), plus phone-local preview/input implemented. Requires the authorized ADB helper; five-minute sessions, explicit USB paths, retained grants. Intermittent USB stalls remain unresolved; optional complete-frame repeats and pre-encoding before startup did not establish a fix. Do not label this a standalone/stable desktop release. See docs/RUNTIME_METADATA.md for evidence and limitations.
