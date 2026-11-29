# RACERTECH Android driver static analysis

The user-supplied archive was examined locally with Androguard (DEX instructions) and GNU readelf/objdump (ARM64 ELF). The table and offsets below refer to these exact inputs. No vendor code was executed during this analysis.

| Input | SHA-256 |
| --- | --- |
| `base.apk` | `392808c8f74a9e5ecda88562663f7e5560474155cb92f310626c4028e06f8e69` |
| `lib/arm64-v8a/libjxenc1.0.so` from ARM64 split | `62ce0998f25ee799e72a36521c50d7559b73bdcf20242bcad85f7d2b47995cab` |

## Verified in the binaries

| Stage | Static evidence |
| --- | --- |
| Enumeration | DEX `sx.b()` iterates `UsbManager.getDeviceList().values()` and returns the first device with vendor `0x34C7` and a PID in its allowlist. It uses USB path for logging and never uses serial for selection. |
| Open and claim | `sx.d()` opens the selected device, scans for the first bulk OUT and looks for interrupt IN endpoints. `UsbVirtualDisplay.w(sx)` replaces a static connection/interface/endpoint and claims with `force=true`. PEAQ diagnostics use `force=false`. |
| JNI initialization | `jxService.x()` invokes the above flow then passes **product ID** to `JxEncode.jxInit(int)`. It uses the returned first two integers as width/height and falls back to 640×1136 if both are zero. `JNI_OnLoad` at `0x44294` registers native methods and sets up a process-wide USB helper. Native `jxInit` creates capture/device objects. |
| Resolution | Native `usbdev::GetEDIDSize` and `GetEDIDData` use the control helper. DEX `UsbVirtualDisplay.F(int,int)` has a separate direct vendor control path for dimensions, sending two little-endian 16-bit values with the selected interface index. The DEX reconnect path logs resolution clearing and retries the real resolution, then requests a full refresh. The request sequence taken by either physical panel remains unverified. |
| Control | ELF `usbdev` has distinct helpers for status, EDID, version, power, resolution, command, quantization tables and reconfiguration. `SetCommand` uses vendor interface OUT setup `0x41/0x82`. An ISP-related function also exists and is outside the display protocol work. Native helpers use JNI calls to Java's USB bridge. Bundled libusb exports alone do not establish that normal Android mirroring calls them. |
| Frame input | DEX creates an `ImageReader` and a MediaProjection virtual display. `UsbVirtualDisplay.a(UsbVirtualDisplay, Image)` reads plane buffer and stride metadata and calls `jxStartEncode`. Native code obtains the direct buffer address and calls `EncodeEngine::StartEncode`. |
| Encoding | ELF has separate analysis/compression/transmit stages. `BlockEncoder::Compress` calls `EncodeUnit::EncodeBlocks`, which calls `encode_block`. JPEG/raw helpers and quantization-table paths exist. DEX sends a full-refresh request in recovery paths and calls `jxDelete` on teardown. |
| Framing and transport | `BlockEncoder::get_bitstream` (ELF `0x3f798`) writes a 32-bit word before copied block data and has a terminal-word/padding path. `usbdev::Write` calls native `BulkTransfer` (ELF `0x45cb0`), which has a size-dependent chunking path and calls the Java bridge. DEX `UsbVirtualDisplay.bulkTransfer` uses the saved bulk OUT endpoint and advances the buffer offset on short writes. USB packet sizes, Java transfer chunks and encoder records are separate units. |

### JNI registration map

| DEX declaration | ARM64 entry in this image |
| --- | --- |
| `jxVersion(): int` | `0x44404` |
| `jxInit(int): int[]` | `0x44434` |
| `jxDelete(): void` | `0x448ec` |
| `jxStartEncode(ByteBuffer,int,int,int,int,boolean): void` | `0x4490c` |
| `JxGetMessage(char[]): int` | `0x44bb4` |
| `JpegEncode(ByteBuffer,int,int): void` | `0x44cc0` |
| `jxSetDebugMask(int): void` | `0x45200` |
| `jxRequestFullRefresh(): void` | `0x45228` |
| `jxDumpCompressBuffer(String): void` | `0x453b8` |
| `jxDumpRawRingSlots(String): void` | `0x454a0` |

The DEX also declares `jxSetResolution(int,int): boolean` and `jxReinitDevice(): boolean`. Neither appears in this ELF's ten-entry registration table. The observed Java recovery calls use the Java USB resolution path. The two extra JNI declarations should remain unresolved until matched to a native implementation.

## Inferences and open questions

- First-match enumeration and shared static Java USB fields explain why this path targets one attachment at a time. Native shared state provides further evidence that duplicating Java encoder objects in one process would be insufficient. Independent processes were not tested.
- Block analysis and full-refresh support suggest incremental updates. The bytes required for a first full frame, record field meanings, codec variants, exact padding/alignment and device acceptance conditions need wire evidence.
- Names like EDID, quantization table and resolution describe code paths. They do not establish ordering, response lengths, supported modes or which branches run on VID:PID `34C7:2114`. The recovery path may differ from cold start.

## v0.4 static call graph

All APK entries in the supplied archive were inventoried. The only shared library is `lib/arm64-v8a/libjxenc1.0.so` in `split_config.arm64_v8a.apk` (split SHA-256 `9279645f19f56d14836e64bcc77e5dd4ebc4875fd021af5952722304277e9755`). ELF identifies it as little-endian AArch64. The archive and extracted analysis inputs are outside Git.

| Stage | Observed call edges and ordering |
| --- | --- |
| Discovery and attachment | `jxService.x → sx.b → UsbManager.getDeviceList`. Selection is first VID/PID match. `sx.d → openDevice → scan endpoints`. `UsbVirtualDisplay.w → claimInterface` and save connection, interface, bulk endpoint and interface ID in shared fields. `jxService.x → jxInit(productId)` follows claim. |
| Initialization and resolution discovery | At `0x44478–0x44504` PID `0x2114` falls into the default branch, setting `g_usbBulkChunkLen=4096` and selecting the capture/engine path. The three special PID branches set 16384. The default creates `Capture` and `usbdev`, conditionally calls the capture vtable, then reads EDID size → requests EDID data with selector 1 → calls `GetResolution` if the reads and allocation succeed (`0x44680–0x4472c`). The Java 640×1136 fallback is a software default. Supported panel modes require independent evidence. |
| Encoder setup | `jxStartEncode → EncodeEngine::StartEncode` on the default path. `EncodeEngine::Run` and event-driven analysis, compression and transmit stages operate on shared engine state. In the transmit setup branch at `0x3d804–0x3d928`, `GetQuantTable` feeds three `SetQuantTable` calls with 138 bytes each and selectors 1, 2 and 3 in order, followed by `SetResolution`. The resolved vtable slots are +56 and +48 from the address point. Table write errors are logged and the code continues through this setup branch. The branch is gated by a frame flag and availability of the device object. The alternate PID initialization path at `0x44780–0x447d0` calls `init_encode → get_encode_DQTinfo → SetQuantTable` (conditional, length 138, selector 1) `→ SetResolution`. Vtable targets for the latter two are resolved by ELF relocations. This alternate order does not establish the order for PID `0x2114`. |
| Control bridge | Native device helpers → `ControlTransfer` (`0x45aa4`) → JNI Java `UsbVirtualDisplay.controlTransfer` → Android connection. Java returns a failure for an absent connection or exception. Native read helpers test for a positive return, so a return accepted by the vendor code can still be shorter than requested. |
| Frame input and compression | `UsbVirtualDisplay.d` starts mirroring. MediaProjection virtual display feeds an `ImageReader`, whose image callback passes a direct plane buffer and stride metadata to `jxStartEncode`. Analysis feeds `EncodeEngine::Compress → BlockEncoder::Compress → EncodeUnit::EncodeBlocks → encode_block`. `BlockEncoder::get_bitstream` builds the record buffer. |
| Send | `EncodeEngine::Transmit → usbdev::Write` via vtable slot +72 at `0x3d998`, then `BulkTransfer → UsbVirtualDisplay.bulkTransfer → UsbDeviceConnection.bulkTransfer`. The native write asks for length plus one (`0x4641c`). Native chunking uses the initialized chunk size and exits on a negative bridge result. Java advances the offset on positive short writes and tracks repeated failures for reconnect. The extra byte's value and wire role are unresolved. A 4096-byte host chunk differs from the observed 512-byte USB endpoint max packet. |
| Refresh and recovery | The guarded Java startup recovery in `d` clears resolution through `F(0,0)`, posts the resend after 500 ms and reaches `B`, which retries the real dimensions up to three times and requests full refresh on success. `jxRequestFullRefresh` at `0x45228` tries a lock. On the default branch it sets a flag when the capture object exists. The alternate branch can fetch and resend the last bitstream. |
| Shutdown and failures | `UsbVirtualDisplay.f` stops mirroring, calls `jxDelete`, and attempts interface release and connection close where still present. Mirroring teardown closes the reader and waits on the reader thread with a bounded join. Native teardown can also call the Java close bridge. DEX logs short or failed transfer and reopen paths. The device's post-stop state and the safe recovery from a partial frame remain unverified. |

### Control setup values verified statically

Values below are arguments at call sites in this image. They describe potential transfers. No transfer was performed or observed for this analysis. For native helpers the index comes from the signed 16-bit field at `usbdev+24` (initially zero, with a setter at `0x45fc0`). Java `F` uses the selected interface ID in `K0`. Native timeout comes from the object field initialized by `jxInit` to 100 ms. Java `F` uses 500 ms and tests for a nonnegative result.

| Call site | bmRequestType | bRequest | wValue | Length and data |
| --- | --- | --- | --- | --- |
| `GetStatus` `0x460b0` | `0xC1` | `0x40` | 0 | 2 IN, caller retains first byte |
| `GetEDIDSize` `0x46104` | `0xC1` | `0x41` | 0 | 2 IN, read as little-endian size in initialization |
| `GetEDIDData` `0x46150` | `0xC1` | `0x41` | Low 16 bits of selector | 128 IN, selector 1 at the initialization call sites |
| `GetTargetVersion` `0x4619c` | `0xC1` | `0x43` | 0 | Caller length IN |
| `GetPowerStatus` `0x461dc` | `0xC1` | `0x44` | 0 | 2 IN |
| `SetResolution` `0x4621c`, DEX `F` | `0x41` | `0x81` | 0 | 4 OUT, little-endian uint16 width followed by height. Native polls status before and after, with 10 ms sleeps while status is nonzero. |
| `SetCommand` `0x46390` | `0x41` | `0x82` | Command argument | 2 OUT, same command as little-endian uint16. Command meanings and required ordering unresolved. |
| `SetQuantTable` `0x46470` | `0x41` | `0x83` | Table selector | Caller-supplied length and table bytes. Required tables and byte layout for PID `0x2114` unresolved. |
| `SetReConfig` `0x4655c` | `0x41` | `0x8B` | Caller argument | 2 OUT, both bytes zero. Applicability unresolved. |

### Encoder buffer layout verified statically

At `0x3f7e0–0x3f858`, encoder entries with low three bits equal to 4 are skipped. For each emitted record, the writer stores a little-endian 32-bit word and copies `(word & 0x3fc) + 4` bytes from the associated block storage. At `0x3f874` it sets bit 27 of the last emitted header. It appends little-endian `0xffffd9ff` words through the next 128-byte boundary, including a full 128-byte padding region when the records end on a boundary. An output with zero emitted records has length zero. The offline parser recognizes this layout and reserves the padding sentinel. It exposes the remaining header bits and payload as opaque data.

Coordinate fields, codec modes, pixel order, end-to-end frame completeness, wire framing across USB submissions, initialization and stop ordering on the physical controller, and the relationship of other Java vendor requests to this display path require further evidence. In particular, a buffer that parses successfully provides no evidence that the panel will accept it.
