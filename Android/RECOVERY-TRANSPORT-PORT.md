# Android QEMU Recovery transport

Status: research/implementation specification. This document does not claim that DFU or Recovery is implemented.

## Confirmed architecture

The Android worker currently starts `UsbBridge` before every guest boot. That bridge launches
`libusbmuxd_qemu.so`, which provides the normal-mode usbmuxd path and the QEMU TCPUSB endpoint.
The selected `bootMode` is already passed through JNI as `IT_BOOT_MODE`; this is not the missing link.

The reference QEMU transport uses two independent channels:

1. QEMU TCPUSB: QEMU connects outward to a localhost TCP listener (default port 23592).
2. libirecovery RPC: a Unix-domain socket accepts one request per connection. The RPC request
   header is two little-endian u32 values: operation and payload length. The response is
   signed little-endian i32 result, u32 response length, then response bytes.

The reference operations are:

| Operation | Meaning |
| --- | --- |
| 1 | Query current USB device descriptor/mode and serial |
| 2 | USB control transfer |
| 3 | USB bulk/interrupt transfer |
| 4 | USB bus reset |

The TCPUSB packet header is **five bytes**: address u8, endpoint u8, flags u8, signed transfer length i16 little-endian, followed by OUT data when applicable. A negative reply length of -2 means NAK/retry; -1 is NODEV and -3 is STALL.

## Android port requirements

- Implement the TCPUSB listener and RPC Unix socket in an Android-native helper or a carefully
  lifecycle-managed Kotlin service. Do not run the reference Python server unless an explicit,
  packaged Python runtime is added and tested.
- Preserve the reference transport's descriptor/configuration/serial handling and its device-mode
  transition detection. Do not synthesize USB product IDs.
- Build a pinned upstream libirecovery revision for Android ARM64 with the QEMU transport patch.
  Keep its USB fallback disabled whenever the QEMU socket environment variable is set.
- Keep normal-mode usbmuxd startup unchanged. For DFU/Recovery, start the Recovery transport first;
  only after its sockets are ready should the worker point QEMU at the Recovery TCPUSB listener.
- Preserve the reference handoff to usbmuxd only after a real guest USB descriptor reports the
  normal/restore-kernel PID range. Do not hand off based on the selected UI mode.
- Set strict bounds on RPC payloads, transfer sizes, socket permissions, connection timeouts,
  and child-process lifetime. Use owner-only sockets beneath the app private files directory.

## Required validation sequence

1. Build the bridge and libirecovery for `arm64-v8a`; inspect ELF machine, Android interpreter,
   NEEDED libraries, and 16 KiB page alignment.
2. Run a host-side protocol test against a mock QEMU TCPUSB endpoint for descriptor reads,
   control IN/OUT, bulk IN/OUT, short transfers, NAK retry, reset, disconnect, and malformed frames.
3. Run the emulator with the real SecureROM image and confirm the descriptor reports DFU PID
   `05AC:1227`. This must be read from the emulated USB descriptor, not from app state.
4. Upload only the firmware-matched iBSS for iPod touch 2G / iOS 3.1.3 build 7E18.
5. Confirm the descriptor transitions to Recovery PID `05AC:1281`.
6. Reboot normally and confirm the existing usbmuxd path still works.
7. Verify process death, stop/restart, stale socket cleanup, and failed bridge startup do not leave
   QEMU pointing at a dead socket.

## Firmware identity guard

Do not reuse iBSS from build 5F138. The target here is build 7E18; the iBSS must be extracted from
the matching 7E18 recovery firmware and its hash recorded in the test report.

## Current blockers

- The Android tree packages usbmuxd and its dependencies but does not yet package a QEMU-specific
  libirecovery build.
- The reference bridge is Python; there is no confirmed Python runtime in the APK.
- The current `UsbBridge.kt` unconditionally selects the usbmuxd bridge, including for DFU and
  Recovery.
- No end-to-end DFU descriptor or iBSS-to-Recovery transition has yet been validated on Android.

This document is a porting contract and test checklist, not a claim of working Recovery/DFU.

## Additional integration findings (2026-12-05)

- QEMU's ipod_touch_usb_otg.c reads IT_USB_TCP as host:port and is the TCP client. Its fallback port is 1235, while the reference Python bridge listens on 23592 by default. Android must set an explicit matching endpoint (for example 127.0.0.1:23592) before QEMU initializes; relying on either default will leave the endpoints mismatched.
- The Android worker currently starts UsbBridge.start() before Native.start(). That method sets IT_USB_TCP to a Unix socket path consumed by the existing usbmuxd QEMU backend. A Recovery bridge must choose a different endpoint and process lifecycle deliberately; simply starting both listeners or overwriting the environment after QEMU starts is not sufficient.
- UsbBridge.kt already provides useful lifecycle patterns: private per-worker directories, owner-only sockets, stale-child cleanup, a bounded readiness wait, and child termination. A new bridge should follow these protections without retiring the existing usbmuxd daemon until a real descriptor-based handoff is implemented.
- The existing Android dependency build uses NDK API 29 and validates packaged executables as AArch64 Android PIEs. The upstream libirecovery-qemu/build.sh is macOS-specific (-dynamiclib, .dylib, Apple linker flags) and cannot be copied into the Android recipe unchanged. Its source pin and transport patch are useful inputs, but the build recipe and ABI/link checks must be ported.

These findings are source inspections only. No Android bridge binary, libirecovery binary, APK, or device-mode transition has been built or tested by this change.

## High-value upstream validation discovery (2026-12-05)

The exact pinned QEMU engine revision (1955aea6930119c34b968c0596dc3cd72d67e839) already contains a documented successful N72 real-ROM validation in docs/research/n72-dfu-recovery.md and contrib/ipod-restore/libirecovery-qemu/README.md. The documented run used the real S5L8720 SecureROM, enumerated DFU as PID 1227, queried CPID 8720 / n72ap / iPod2,1, uploaded an unmodified stock iBSS with irecovery, and re-enumerated as Recovery PID 1281. The README further reports stock idevicerestore reaching the restore ramdisk. This is stronger evidence than a UI-mode or timer simulation: the upstream QEMU USB OTG and TCPUSB implementation has already passed a real-ROM DFU-to-Recovery path in its reference environment.

Critical qualification: the documented iBSS was from build 5F138 (iOS 2.1.1), not this project's target build 7E18 (iOS 3.1.3). Therefore it proves the transport/USB/ROM architecture, but does not prove that the 7E18 iBSS image has been accepted. Do not substitute the 5F138 iBSS into the 7E18 device profile; validate with the firmware-matched 7E18 iBSS.

The same research documents a separate ECID limitation: the original emulated chip-ID fuse words read as zero, so the guest reports ECID zero and stock idevicerestore cannot select the device normally. A later read-only fuse-property model was used to supply a nonzero test ECID and get host target selection working. This is a restore/host-selection issue, not the cause of initial DFU enumeration or the DFU-to-Recovery PID transition.

Consequently, the largest remaining Un1box-specific gap is porting the already-proven host transport stack to Android (libirecovery QEMU socket transport plus bridge lifecycle), then testing the 7E18 iBSS separately. The pinned engine should not be rewritten to invent DFU/Recovery state transitions unless Android-side tests show the existing implementation regresses.

Evidence paths in the pinned upstream engine: docs/research/n72-dfu-recovery.md; contrib/ipod-restore/libirecovery-qemu/README.md; hw/arm/ipod_touch_usb_otg.c; hw/arm/ipod_touch_tcp_usb.c.

## Critical Android bridge topology mismatch (2026-12-05)

The existing Android UsbBridge is not a drop-in host for the upstream recovery bridge. UsbBridge launches libusbmuxd_qemu; QEMU dials its Unix qemu.sock via IT_USB_TCP, while libimobiledevice clients use its separate mux.sock. The upstream recovery design instead requires QEMU to dial a TCPUSB listener (or a dedicated Unix listener implementing the same 5-byte packet protocol), while libirecovery talks to a second Unix RPC socket. These are different protocols and roles even though both are described as USB bridges.

Therefore, pointing IRECV_QEMU_SOCKET at the existing UsbBridge qemu.sock is invalid: that socket speaks the TCPUSB packet protocol, not the libirecovery RPC framing. Conversely, pointing QEMU IT_USB_TCP at the libirecovery RPC socket is also invalid. Both endpoints need an explicit adapter topology.

Safe integration choices are: (A) implement an Android-native service with a TCPUSB listener for QEMU plus a separate Unix RPC listener for libirecovery, and a tested handoff to the existing usbmuxd-QEMU bridge after the guest enters normal mode; or (B) extend the existing USB daemon only if its protocol boundary can be changed without breaking normal usbmuxd clients. Option A is the lower-risk separation. Keep the current normal-mode UsbBridge intact until the DFU/recovery bridge has readiness checks, mode detection from real USB descriptors, bounded transfer handling, and handoff tests.

Important QEMU detail: IT_USB_TCP accepts either host:port or an absolute Unix socket path. In this revision QEMU is the client. The current Android path sets IT_USB_TCP to qemu.sock, which is correct for the existing usbmuxd-QEMU daemon, but it is not the upstream TCPUSB recovery listener unless that listener is deliberately implemented on that socket with the exact 5-byte TCPUSB framing.



## Verified TCPUSB protocol requirements and reference-helper status (2026-12-05)

The pinned engine's canonical `docs/tcp-usb-protocol.md` and matching header define a **5-byte** packed frame: `addr:u8, ep:u8, flags:u8, length:i16-le`. The Python reference uses `struct.Struct('<BBBh')`, confirming the same layout.

The canonical host sequence is `hello -> reset -> guest programs DCFG/EP0 -> enumdone -> SETUP on EP0`. The device implements the hello response on endpoint `0x7f`, with magic `0x42535554`, protocol version 1 and maximum transaction 32767. The device source explicitly preserves compatibility with hosts that do not send hello, but an Android implementation should perform and validate the handshake as specified.

**Correction to an earlier investigation:** the checked-in Python `TCPUSB.device_descriptor(reset=True)` does send both reset and enumdone flags, in that order, with a 50 ms delay between them. It does not omit enumdone. The helper then issues the device-descriptor request. Therefore the earlier claim that this helper skipped enumdone was wrong and is withdrawn.

A remaining point to validate is whether the fixed 50 ms delay reliably allows the guest to program DCFG/EP0 before enumdone on all target boots. The protocol specification requires that ordering; the helper does not explicitly observe a guest-ready signal before sending enumdone. Treat this as a timing/robustness test, not a proven defect.

Implementation acceptance tests must cover: 5-byte framing and signed little-endian length; hello validation; NAK (-2) retry; NODEV (-1) and STALL (-3); reset/guest-ready/enumdone ordering; SET_ADDRESS reflected in reply addr; 32767-byte ceiling; short OUT/ZLP semantics; partial IN semantics; TCP_NODELAY; and a real-ROM DFU -> matching-build iBSS -> Recovery PID/mode transition. Keep these as gates before wiring the service into EngineService.


## Android worker mode-selection proof (2026-12-05)

The current `EngineService.startRecordOrThrow` checks that non-normal modes target `n72ap`, then unconditionally calls `usb.start(...)` before setting boot-mode environment and calling `Native.start(..., bootMode)`. `UsbBridge.start` always launches `libusbmuxd_qemu.so`, sets `IT_USB_TCP` to that daemon's `qemu.sock`, and exposes only its `mux.sock` to the app service. There is no branch selecting a libirecovery RPC socket or a separate recovery listener for `dfu` / `recovery`.

This confirms the Android mode-selection gap is in the worker's bridge orchestration, not in the JNI boot-mode argument: the same normal-mode daemon is started for all three modes. Do not change this call yet. A safe implementation needs a RecoveryBridge with both endpoints and a readiness result, followed by a mode-specific choice before `Native.start`; normal mode must keep the current UsbBridge path. Also account for stop/error cleanup so only the bridge started by that worker is stopped.

Reference timing detail: `tcp_usb.py` currently sends RESET, sleeps 50 ms, sends ENUMDONE, sleeps 50 ms, then performs descriptor setup with NAK retry. Add repeated cold/warm boot tests around this timing; do not assume 50 ms proves the guest has programmed DCFG/EP0.

## Upstream bridge handoff details and Android port boundary (2026-12-05)

Further inspection of the pinned reference implementation shows that the Python bridge is more than two socket listeners:

- Its TCP listener accepts the QEMU TCPUSB connection; its Unix listener serves libirecovery RPC. RPC operation 1 reads the live USB descriptor and serial, operations 2/3 perform control and bulk/interrupt transfers, and operation 4 resets the emulated USB bus.
- It retains the QEMU TCPUSB connection across DFU/iBSS mode changes. On a real descriptor PID in the restore-kernel range (0x1290..0x12af), it hands that same live connection to usbmuxd-QEMU and relays bytes bidirectionally. This is the real transport handoff; selecting a UI mode is not a substitute.
- The reference handoff currently expects a TCP `host:port` usbmuxd endpoint. Android's existing `UsbBridge.kt` instead configures `USBMUXD_QEMU_ADDR` as a private Unix socket path (`qemu.sock`). Therefore the reference Python bridge cannot be dropped into Android unchanged. The native/Kotlin port must either support a Unix-domain handoff target or introduce and test a local TCP-to-Unix adapter. It must not silently point at `mux.sock`, which is the libimobiledevice-facing socket, not QEMU's raw USB stream.
- The current Android daemon exposes its QEMU-facing socket only after it is started. A recovery-mode worker therefore needs a deliberate handoff lifecycle: start the QEMU-facing usbmuxd endpoint in a dormant/ready state (or start it on handoff), then transfer the still-live guest TCPUSB stream to that endpoint. Do not start two competing readers on the same guest connection.
- The pinned libirecovery adapter's `build.sh` downloads only `libirecovery.c` and its public header at revision `93c117c29b1f6669bc4ceca8b84e1df06449fe33`, patches the source, and links against libusb plus libimobiledevice-glue. Its final command is macOS-specific (`-dynamiclib`, `.dylib`, Apple install-name/version flags). Android needs a separate NDK build recipe and explicit Android link/runtime checks; copying that command is not a valid port.
- The adapter's RPC code uses fixed 8-byte request/response headers and bounds reply length against caller capacity; its request payloads include a 12-byte control or bulk header. The Android implementation must preserve these exact layouts, validate operation-specific minimum payload lengths before reading fields, cap total payloads, and test partial socket I/O. The reference source comment says RPC integers are little-endian; its current implementation uses native integer memory representation, which matches Android arm64's little-endian ABI but should be made explicit with LE encode/decode helpers in a portable Android implementation.

This narrows the implementation plan: port the protocol behavior, not the Python process as-is; provide TCPUSB listener + RPC Unix listener + descriptor-driven raw-stream handoff to Android's QEMU usbmuxd socket; build libirecovery as an Android ARM64 shared library; then wire worker mode selection only after both sides have readiness and cleanup tests.

## Existing Android packaging reuse and lifecycle constraints (2026-12-05)

Inspection of the checked-in Android packaging recipe narrows the native port further:

- `Android/packaging/build-mobile-android.py` already builds and pins static Android ARM64 versions of OpenSSL, libusb, libplist, libimobiledevice-glue, libusbmuxd, libtatsu, and libimobiledevice. It packages the QEMU-specific usbmuxd executable as `libusbmuxd_qemu.so` and validates native dependencies against an allowlist.
- Consequently, the Android libirecovery port should reuse the already-built libusb and libimobiledevice-glue static archives and the same NDK/sysroot/pinning/checksum discipline. It should not introduce a second, unpinned dependency stack. The current CMake target is JNI/runtime-focused and imports engine shared libraries; the packaging script is the more natural place to build and stage an additional `libirecovery_qemu.so` (or an explicitly named shared library) for the app's native library directory.
- `EngineService.startRecordOrThrow` currently starts `UsbBridge` and waits for its two sockets before it sets the rest of the guest environment and calls `Native.start`. `IT_USB_TCP` is set by `UsbBridge.start` to the daemon's `qemu.sock` path. A Recovery worker cannot merely start a second bridge after this call: QEMU reads the transport environment while initializing.
- The service's normal USB daemon is stopped from `onDestroy`; the daemon is also configured with a parent-death signal tied to the worker process. A new recovery worker must preserve that ownership model and must not let an executor thread exit immediately after forking a child. Startup failures must unwind only the child process/socket directory created by that worker.
- The current Android usbmuxd process already owns the QEMU-facing Unix listener from the beginning of a session. A descriptor-driven Recovery-to-usbmuxd handoff therefore needs an explicit supported way to pass the accepted guest stream into that daemon. The Python reference's TCP relay is not sufficient evidence that the Android daemon can accept an already-connected Unix stream. Before implementing the handoff, inspect or extend the pinned usbmuxd QEMU backend to accept an inherited/SCM_RIGHTS stream or add a small, tested adapter that terminates the guest stream and forwards bytes to the daemon's supported TCP endpoint. Do not assume the daemon can adopt a connected socket just because it listens on a Unix path.
- This is now the key source-level blocker to resolve before changing `EngineService`: determine whether the pinned QEMU usbmuxd backend supports a TCP listen endpoint, a passed file descriptor, or only the `USBMUXD_QEMU_ADDR` Unix path, and add a focused integration test for the chosen handoff. Until then, no production Kotlin mode switch is justified.

## Correction: pinned Android usbmuxd already supports a TCP QEMU listener (2026-12-05)

A direct read of the exact pinned daemon source `samhenrigold/usbmuxd/src/usb-qemu.c` at revision `5cb90897479b9021a69db9698fea071ef7b2eceb` resolves the previous handoff blocker:

- `usb_init()` treats an absolute `USBMUXD_QEMU_ADDR` as a Unix-domain listener, but also accepts `host:port` (or a port alone) and creates an IPv4 TCP listener. The default host is loopback, `127.0.0.1`.
- Therefore the Android daemon is not limited to Unix sockets. The current Kotlin wrapper chooses a Unix path, but the pinned native backend already has the TCP mode needed by the reference Recovery bridge.
- A viable topology is now concrete: QEMU's `IT_USB_TCP` connects to the Recovery bridge's TCPUSB listener (for example, loopback port 23592); the Recovery bridge's RPC endpoint remains a private Unix socket for libirecovery; when a real restore-kernel PID is detected, the bridge relays the still-live guest TCPUSB stream to the daemon's separate loopback TCP listener (for example, 127.0.0.1:23593). The daemon can be configured with `USBMUXD_QEMU_ADDR=127.0.0.1:23593`. The two listeners must use distinct ports, and both must be ready before QEMU starts.
- This avoids changing usbmuxd to adopt an already-connected descriptor and avoids a TCP-to-Unix adapter. It does require a mode-aware Android `UsbBridge` configuration that selects the daemon's TCP listener for the recovery session, while the normal session retains its current Unix socket behavior.
- Port allocation must be collision-safe per worker. Reserve/select distinct loopback ports, start both listeners, verify readiness, then set `IT_USB_TCP` and call `Native.start`. The Recovery bridge owns the first listener and RPC socket; usbmuxd owns the second listener. On shutdown, stop both child processes and remove only that worker's private socket/run directory.
- This correction supersedes the earlier concern that the Android daemon might only accept a Unix socket. The reference bridge's TCP handoff model is compatible with the pinned daemon's TCP listener at the transport level. The Android Recovery bridge and the libirecovery NDK build are still unimplemented and untested.

## Reference bridge audit: connection ownership, RPC serialization, and Android port plan (2026-12-05)

Audited the pinned upstream `usb_recovery_bridge.py`, `tcp_usb.py`, and `libirecovery-qemu/transport.inc` at qemu-ios commit `1955aea6930119c34b968c0596dc3cd72d67e839`.

### What the reference actually does

- QEMU opens one TCP connection to the bridge's TCPUSB listener. The bridge owns that accepted socket while libirecovery RPC requests are served over a separate Unix-domain listener.
- RPC operation 1 reads the real device descriptor and PID; it does not invent a mode. It re-enumerates after a reset or PID change and returns the real serial string.
- Operations 2 and 3 issue USB control and bulk/interrupt transactions through the same TCPUSB connection; operation 4 issues the bus reset.
- Once PID is in `0x1290..0x12af`, the bridge opens a TCP connection to usbmuxd's QEMU listener and starts a bidirectional relay between that socket and the already-accepted QEMU TCPUSB socket. The bridge then stops accepting libirecovery ownership of that guest link.
- The Unix RPC endpoint remains separate from both TCP endpoints. It is not the QEMU TCPUSB socket and not usbmuxd's client-facing mux socket.
- The Python reference serializes all RPC operations with one lock. This is important: two concurrent libirecovery calls must not interleave frames on the one QEMU TCPUSB stream.

### Porting issues found; do not copy the Python source blindly

- The reference server's accepted TCPUSB connection has a 5-second socket timeout during USB operations; the relay explicitly clears the timeout before selector-based forwarding. Android port must preserve this transition and must close both ends on EOF/error.
- The reference's Unix RPC handler reads the 8-byte request header and caps total request size at 1 MiB. Android should validate the operation-specific minimum and exact payload shape before decoding fields: op 1 and op 4 require zero payload; op 2 requires at least 12 bytes and a bounded OUT body; op 3 requires at least 12 bytes and a bounded OUT body. Reject truncated and oversized requests without reading past the supplied payload.
- The reference op 2 and op 3 unpack fixed headers from the first 12 bytes; a hardened Android implementation must explicitly check payload length before unpacking. It must also cap reply sizes, use explicit little-endian integer helpers, handle partial socket reads/writes, and return a signed result plus response length.
- The Python listener sets a 3-second timeout on its TCP accept socket. Its `connect()` loop does not visibly catch `socket.timeout` around `accept()`; this is a reference robustness issue. The Android implementation should use a deadline-based accept loop that retries timeout until the full connection deadline expires.
- The bridge hands off based on actual descriptor PID in the restore-kernel range, not on a timer, requested UI mode, or guessed state. Preserve this invariant.
- The TCPUSB connection is a framed transaction protocol until handoff. After handoff, it becomes an opaque byte stream between QEMU and usbmuxd. The relay must not parse, buffer, or rewrite frames once ownership transfers.
- Since the Android app does not currently establish a Python runtime for this service, the APK implementation should be native (C/C++ or another already-supported runtime) rather than assuming the upstream Python script can be launched.

### Concrete Android process/socket topology

Use distinct per-worker endpoints and explicit readiness checks:

1. Recovery bridge TCPUSB listener: loopback, worker-selected port (reference default 23592).
2. Recovery bridge RPC listener: private Unix socket, owner-only permissions; publish as `IRECV_QEMU_SOCKET`.
3. usbmuxd QEMU TCP listener: loopback, a different worker-selected port (e.g. 23593); publish as `USBMUXD_QEMU_ADDR`.
4. Set `IT_USB_TCP` to the Recovery bridge TCPUSB listener before `Native.start`.
5. Start both services and verify both listeners are ready before QEMU initializes. Keep the existing normal-mode Unix-socket path unchanged.
6. Recovery bridge owns the QEMU-facing TCPUSB accepted socket and the RPC listener. usbmuxd owns its TCP listener. During handoff, the bridge connects to usbmuxd, then relays both directions until either side closes.
7. On startup failure, stop only children started by this worker and remove only its private RPC socket/run directory. On normal shutdown, stop the recovery bridge and usbmuxd under the existing worker ownership model.

### Required implementation tests before enabling Recovery in EngineService

- RPC framing: split headers/payloads across multiple writes; short reads; early EOF; zero-length payload; malformed operation; signed negative result.
- Bounds: request over 1 MiB; short op 2/op 3 header; inconsistent OUT payload length; IN reply over capacity; negative or over-limit transfer size.
- Serialization: two concurrent RPC clients cannot interleave TCPUSB frames.
- TCPUSB: 5-byte header, signed little-endian status, hello/version negotiation, NAK retry, NODEV, STALL, address updates, reset then enumdone, 32767-byte transfer ceiling.
- Enumeration: genuine n72ap SecureROM DFU descriptor, upload only the matching 7E18 iBSS for the target profile, then confirm actual Recovery PID and iBoot identity.
- Handoff: confirm the same live QEMU connection is relayed byte-for-byte to usbmuxd; verify bidirectional traffic, EOF, cancellation, and no second reader on the guest stream.
- Lifecycle: startup readiness, port collision, process death, worker stop, stale socket cleanup, and a fresh subsequent boot.

The reference code proves the transport design, but it does not prove that the Android port is implemented or that the target 7E18 iBSS has booted. Do not enable the production non-normal-mode path until the bridge, NDK libirecovery build, and integration tests exist.

## APK build integration points (verified against the current workflow)

The Android workflow already has a dedicated mobile-services build/cache/staging step:

- `.github/workflows/android-perf-apk.yml` builds mobile services through `Android/packaging/build-mobile-android.py`, caches the output under `ci/mobile-services-built`, and stages `*.so` into `ci/mobile-services/arm64-v8a`.
- The cache key includes `Android/native-services/lt_appservice.c`, the Android packaging directory, `build-support/dependencies.json`, and `build-support/patches/*`. A new bridge source and any new bridge build recipe/patch must be included in that key, or a stale cached bridge could be packaged.
- The workflow currently validates only `liblt_appservice.so` and `libusbmuxd_qemu.so` in the mobile-services output, and later passes the staged directory as `-PmobileServicesArm64` to Gradle. The APK package check and workflow summary also enumerate the existing helper names. A new `libirecovery_qemu.so` and `libusb_recovery_bridge.so` therefore need explicit presence/ELF/NEEDED checks, staging, cache-key inputs, and APK inventory checks.
- `build-mobile-android.py` already compiles Android AArch64 PIE executables and strips/validates them. A bridge executable can follow this established pattern. A libirecovery transport adapter can be built against the existing static libusb and libimobiledevice-glue archives; however, the current `ORDER`/recipe stamp and `--matches` logic must be extended so changes to the new source, pinned libirecovery revision, patch, and adapter source invalidate stale outputs correctly.
- Do not add binaries to the app until the build recipe proves they are Android AArch64 PIEs with only allowed system NEEDED libraries, and the workflow verifies the APK actually contains them uncompressed/extractable in `nativeLibraryDir`.
- The existing workflow is a manual dispatch / PR build workflow, not proof that a build has run for this research branch. No APK or successful Actions run is established by this inspection.

## Pinned libirecovery adapter audit: Android blockers (2026-12-05)

The reference adapter was inspected at the exact source pin used by its build script:

- libirecovery revision: `93c117c29b1f6669bc4ceca8b84e1df06449fe33`
- Inputs: `src/libirecovery.c`, `include/libirecovery.h`
- Local patch inputs: `patch.py` and `transport.inc`
- The upstream build script fetches the two raw files at that revision, inserts the transport helpers, and builds a macOS `.dylib`. It does not provide an Android build or an Android linker/runtime validation.

The adapter is small enough to port without importing the Python runtime, but it is not safe to ship unchanged:

1. **Socket I/O hardening:** `qio()` treats every interrupted or transient `send/recv` as a fatal transport error and calls `send()` with flags 0. The Android port should retry `EINTR`, use `MSG_NOSIGNAL` (or an equivalent process-safe SIGPIPE policy), and distinguish EOF from timeout and other errors. A peer closing a socket must not be allowed to terminate the app-service process.
2. **Wire encoding:** the reference adapter copies native integer memory directly into RPC headers and transfer payloads. That happens to match little-endian arm64, but the Android port should use explicit little-endian read/write helpers for every u16/u32/i32 field, including the control and bulk 12-byte headers. This makes the wire contract independent of compiler alignment and host ABI.
3. **Bounds before access:** validate operation-specific minimum payload sizes before reading the 12-byte control/bulk headers; require exact or explicitly permitted payload lengths; cap transfer lengths to the TCPUSB 32767-byte transaction limit (with deliberate chunking for larger restore uploads); and validate signed result/response lengths before allocation or copying.
4. **Timeout behavior:** the reference uses one 30-second socket timeout for every RPC. The Android service needs bounded per-operation deadlines and cancellation tied to its owning worker, so a stuck transfer cannot indefinitely block stop/restart.
5. **Patch reproducibility:** `patch.py` inserts code by searching for source function signatures and does not itself verify that the source files match the intended byte hashes or that the patch has not already been applied. The Android recipe must pin and verify both downloaded source files, validate each expected insertion point exactly once, and include the patch and adapter sources in its build-recipe stamp and Actions cache key.
6. **Event thread lifecycle:** the adapter's event subscription creates a polling pthread and joins it during unsubscribe. The Android port must ensure unsubscribe is always reached on worker shutdown and that callback ownership cannot outlive the libirecovery context. Test repeated subscribe/unsubscribe, mode changes, bridge disconnect, and worker cancellation.

### Build integration consequence

Do not add the macOS `build.sh` to the Android workflow. Add a distinct ARM64 Android shared-library build step to `build-mobile-android.py`, using the already-built static libusb and libimobiledevice-glue archives and the existing NDK API 29 toolchain. Link with `-shared -fPIC`, hidden/default symbol visibility as appropriate, 16 KiB maximum page alignment, and only the approved Android system dependencies; inspect the resulting ELF `NEEDED` list and exported libirecovery API. Keep the recovery bridge executable and libirecovery shared library as separate artifacts: one owns the TCPUSB/RPC sockets, the other is the libirecovery client.

The Actions cache currently keys the mobile-services output on `Android/native-services/lt_appservice.c`, `Android/packaging/**`, `build-support/dependencies.json`, and `build-support/patches/*`. Any new bridge source outside those paths must be added explicitly to the cache key. The workflow currently only checks and stages `liblt_appservice.so` and `libusbmuxd_qemu.so`; it must explicitly require, validate, stage, and inventory the new recovery artifacts before they can enter the APK.

These are source-level porting findings. No native adapter, bridge, APK, or DFU/Recovery transition was built or tested by this audit.


## Second-pass executable-path audit: bridge failure cases and transfer semantics (2026-12-05)

Inspected the exact pinned executable sources rather than relying only on the porting notes:

- `usb_recovery_bridge.py` and `tcp_usb.py` at QEMU engine revision `1955aea6930119c34b968c0596dc3cd72d67e839`.
- `transport.inc`, `patch.py`, and `build.sh` in the same revision.
- `libirecovery.c` and `libirecovery.h` at libirecovery revision `93c117c29b1f6669bc4ceca8b84e1df06449fe33`.

### Newly confirmed defects / port requirements

1. **TCP accept timeout is not retried.** The bridge sets the listening TCP socket timeout to 3 seconds, then `Bridge.connect()` loops against a 10-second deadline but calls `accept()` without catching `socket.timeout`. A guest that does not connect inside the first 3 seconds exits the loop via exception instead of continuing to the 10-second deadline. Android must catch accept timeout and retry until the absolute deadline; add a deterministic test where the client connects after >3 seconds but before the deadline.
2. **TCPUSB bulk transfers are deliberately chunked at 16 KiB.** The libirecovery RPC adapter may send a bulk request larger than the TCPUSB per-frame maximum (32767). The Python bridge splits OUT transfers into 16 KiB frames and limits each IN frame request to 16 KiB. This is intentional stream handling, not a protocol mismatch. The Android bridge must preserve ordered chunking, accumulate IN data, stop correctly on short IN, and return the total transferred count. Test payloads around 16 KiB, 32767 bytes, and >32767 bytes.
3. **The bridge's RPC lock protects the one guest stream.** The lock covers connect, descriptor operations, control/bulk operations and handoff. A native implementation must serialize complete RPC transactions, not merely individual socket writes; otherwise concurrent callers can interleave setup/data/status phases on EP0 or bulk endpoints.
4. **The reference libirecovery socket client has process-safety gaps.** `qio()` treats EINTR and all transient send/recv errors as fatal, uses `send(..., 0)` without SIGPIPE suppression on platforms lacking `SO_NOSIGPIPE`, and does not distinguish orderly EOF from timeout. A peer disconnect can therefore surface as a process-level SIGPIPE unless Android uses `MSG_NOSIGNAL` or a deliberate process-wide policy. Port with retry-on-EINTR, bounded deadline handling, explicit EOF/error classes and safe send flags.
5. **RPC response pointer/length consistency needs validation.** The reference `qrpc()` checks the response length against capacity but does not independently reject a nonzero response length when the caller supplied a NULL reply pointer. Harden the Android adapter so `response_len > 0` requires a non-NULL destination and a valid operation-specific capacity before reading the body.
6. **The upstream patch is text-insertion based, not a reproducible patch system.** `patch.py` searches function signatures and inserts early-return branches, but does not verify source hashes, exact match counts, or already-patched state. The Android recipe must verify SHA-256 for both downloaded upstream files, require exactly one match for every hook, fail if any hook is missing/duplicated, and make repeated patch application either safely idempotent or explicitly fail.
7. **The event polling worker has a bounded but nontrivial shutdown delay.** `qevents_poll()` sleeps 100 ms between polls and unsubscribe joins the thread. RPC calls can block for up to 30 seconds. Android shutdown must cancel/close in-flight RPC sockets before joining the event worker, and must ensure callbacks cannot access a destroyed client/context.

### Transfer behavior that must not be simplified

- TCPUSB framing remains a signed 16-bit little-endian transfer length with a 32767-byte positive ceiling.
- Bulk OUT payloads larger than the frame ceiling are sent as ordered 16 KiB chunks; bulk IN is requested in 16 KiB chunks and accumulated until the requested length or a short packet.
- Control transfers use EP0 setup, data phase, and status phase; IN data is read in up-to-64-byte packets. Treating control as a single opaque bulk operation would break enumeration and recovery commands.
- The bridge's descriptor poll re-reads the real PID and reconfigures after reset or mode change. The handoff is based on that descriptor PID and transfers the already-live QEMU TCP connection to usbmuxd; it must not restart QEMU or fabricate a new device state.

### Required additional regression tests

- Delayed QEMU connect at 3.5 seconds succeeds before the 10-second deadline; no-client timeout fails only at the full deadline.
- Concurrent op 1/op 2/op 3 requests serialize without packet interleaving.
- Bulk OUT/IN at 16 KiB - 1, 16 KiB, 16 KiB + 1, 32767, and 32768 bytes; verify byte-for-byte order and total count.
- Control IN/OUT setup, data, and status phases, including short IN and zero-length status.
- RPC response with nonzero body and NULL reply pointer is rejected safely.
- Peer close during every RPC phase does not terminate the process via SIGPIPE; EINTR is retried and deadlines remain bounded.
- Patch application fails closed on source hash mismatch, missing/duplicate hook, or unexpected already-patched source.

These findings are from source inspection only. They do not mean an Android-native implementation or APK exists, and no Un1box DFU/Recovery transition has been tested.


## Android worker lifecycle audit: exact integration seam (2026-12-05)

Inspected the complete start/stop call sites in `EngineService.kt` on base branch `ios-file-manager-redesign`.

### Confirmed current order

- Non-normal modes are restricted to `n72ap`.
- `usb.start(...)` is currently submitted and awaited before `Native.start(..., bootMode)`.
- The boot mode is passed through JNI after USB startup; it is not missing from the native start call.
- `onDestroy()` currently calls `usb.stop()`, then cancels input and tears down media resources.
- The current `UsbBridge.kt` starts the existing usbmuxd QEMU service; that service is not the recovery RPC server and must not be repurposed as `IRECV_QEMU_SOCKET`.

### Required mode-aware lifecycle (do not wire until binaries are implemented)

For `normal`, preserve the current sequence and paths byte-for-byte where possible.

For `dfu` / `recovery`, replace only the current USB startup selection with a dedicated recovery transport owner that performs these steps before JNI/QEMU startup:

1. Create a private per-worker runtime directory and owner-only Unix RPC socket path. Never reuse `mux.sock` or the existing usbmuxd QEMU socket path.
2. Allocate two distinct loopback TCP ports collision-safely: one QEMU-to-recovery-bridge TCPUSB listener and one usbmuxd-QEMU handoff listener.
3. Start the pinned usbmuxd daemon with `USBMUXD_QEMU_ADDR=127.0.0.1:<handoff-port>`, while preserving its separate app-service mux socket.
4. Start the native recovery bridge with its TCPUSB port, RPC socket, and usbmuxd handoff address. Wait for explicit readiness from both daemons; process creation alone is not readiness.
5. Set `IRECV_QEMU_SOCKET` to the private RPC socket and `IT_USB_TCP` to the bridge's TCPUSB endpoint, then invoke `Native.start(..., bootMode)`.
6. Keep the bridge alive for the complete DFU -> iBSS -> Recovery -> restore-kernel handoff. The bridge must transfer the same live QEMU stream to usbmuxd on descriptor PID detection; do not restart QEMU.
7. On every failure and stop path, stop only this worker's children, close active sockets to unblock RPC, join worker threads with bounded deadlines, and remove only paths created inside this worker's private runtime directory.

### Newly important ownership and ordering constraint

The current generic `usb.start()` runs before `Native.start()` for every mode. A naive change that merely sets `IRECV_QEMU_SOCKET` after `usb.start()` would start the wrong daemon topology and leave the native recovery library with an invalid endpoint. The mode-specific transport must be selected and made ready before JNI is entered; normal mode must not inherit recovery environment variables or ports.

### Acceptance gates before enabling the mode in the UI

- Normal-mode boot regression passes with no changed daemon/socket behavior.
- Recovery-mode startup reports each child PID, bound endpoint, readiness state, and owned socket path in the diagnostic log.
- No stale RPC socket, TCP listener, child process, or environment variable survives worker shutdown/restart.
- The bridge can accept a QEMU connection delayed beyond the existing 3-second timeout.
- Descriptor-driven DFU -> Recovery is verified using the matching 7E18 iBSS, not the unrelated 5F138 image.
- The Recovery -> restore-kernel handoff is verified separately and does not claim a full restore unless restore ramdisk and subsequent stages are actually reached.

This is a source-level lifecycle audit and integration specification only. No Kotlin, JNI, C/C++ bridge, build recipe, APK, or UI behavior was changed in this commit.

## Pinned libirecovery adapter audit (2026-12-05)

The pinned libirecovery source revision `93c117c29b1f6669bc4ceca8b84e1df06449fe33`
already contains the device-table entry for `iPod2,1` / `n72ap` / CPID
`0x8720`. Do not add a duplicate device identity entry as part of the Android
port.

The reference socket adapter deliberately sets `client->handle` to a non-NULL
sentinel so upstream `check_context()` accepts the socket-backed client. Its
`irecv_cleanup()` patch must clear that sentinel before the original cleanup
body reaches `libusb_release_interface()` or `libusb_close()`. The checked-in
reference patch does include this cleanup hook. Preserve it and add a regression
test that repeatedly opens/closes a socket-backed client, including ECID mismatch
and event-poll removal paths; removing the cleanup hook would pass an invalid
sentinel to libusb.

The adapter's `qopen()` returns directly from the patched
`irecv_open_with_ecid()`, so it intentionally bypasses upstream's normal
libusb open/configuration/interface/nonce setup sequence. The bridge's initial
`connect()` path must therefore complete descriptor/configuration setup before
the RPC query returns. The Android port must preserve this ordering and test
that DFU and Recovery clients can issue their first control/bulk transfer
immediately after open.

The reference adapter currently uses native integer memory copies for RPC
headers and control/bulk payload fields. This happens to match the little-endian
Android arm64 ABI, but it is not a portable wire-format implementation. The
Android port should use explicit little-endian encode/decode helpers, retry
`EINTR`, suppress `SIGPIPE` (or use `MSG_NOSIGNAL` where available), and
distinguish EOF from timeout. It should also include the proper time header
explicitly for `struct timeval`, rather than relying on transitive platform
includes.

These are source-level audit findings only. The adapter has not been compiled
with the Android NDK in this repository, and no APK or device-mode transition
has been tested.

## Confirmed Android handoff simplification (2026-12-05)

The existing `UsbBridge.start()` already starts the QEMU-only usbmuxd daemon and
waits until both private sockets exist:
- `qemu.sock`: the daemon's QEMU-facing raw USB stream listener, configured by
  `USBMUXD_QEMU_ADDR`.
- `mux.sock`: the separate libimobiledevice-facing mux socket.

It also sets process-wide `IT_USB_TCP` to `qemu.sock`. This means the Android
Recovery bridge does not need to start a second usbmuxd daemon or add a TCP
adapter for the handoff.

Lower-risk worker sequence:
1. Start the existing `UsbBridge` exactly as today, so usbmuxd creates both
   sockets and is ready to receive a handoff.
2. Expose the worker's exact `qemu.sock` path from `UsbBridge` to the new
   Recovery bridge (do not derive it from a guessed PID/path).
3. Start the Recovery bridge with the QEMU TCPUSB listener, the private
   libirecovery RPC socket, and that `qemu.sock` path as its handoff target.
4. After both Recovery listeners report readiness, override `IT_USB_TCP` to
   the Recovery TCPUSB listener before calling `Native.start()`. Keep
   `mux.sock` unchanged for app services.
5. When the live guest descriptor enters PID range `0x1290..0x12af`, the
   Recovery bridge connects to the already-listening Unix `qemu.sock` and
   relays the same TCPUSB stream bidirectionally. It must then stop parsing
   USB frames and leave the opaque stream to usbmuxd.

This preserves the existing daemon, pairing store, and app-service socket.
Normal mode remains byte-for-byte on the current `IT_USB_TCP=qemu.sock` path.
The new code only changes the DFU/Recovery worker's QEMU endpoint after the
Recovery bridge is ready. The bridge must own the handoff connection and must
never let QEMU and the Recovery bridge compete as readers of the same stream.

The current `UsbBridge` implementation does not yet expose `qemu.sock` as a
property, and no Recovery bridge exists. This is an integration design confirmed
from source, not an implemented or tested handoff.

## First Android-side code staged (2026-12-05)

The branch now contains a standalone C wire-format module at
`Android/native-services/recovery/recovery_wire.h`. It encodes and decodes
the packed 5-byte signed TCPUSB header, 8-byte RPC request/response headers,
and 12-byte control/data payload headers using explicit little-endian helpers.
The decoder rejects undefined negative TCPUSB status values and oversized RPC
payloads. The tests cover NAK, STALL, maximum 32767-byte frame, invalid -4
status, RPC bounds, and control/data header byte order.

A strict host compile/run passed with:
`cc -std=c11 -Wall -Wextra -Werror -pedantic`.

The Android workflow now runs this standalone test before the mobile services
build, and its mobile-services cache key includes the Recovery native source
tree. This does not yet compile or package a Recovery service binary.

`UsbBridge.kt` now exposes the existing daemon's private `qemu.sock` path as
`qemuSocket`, setting it only after both sockets are ready and clearing it on
stop. This is the handoff endpoint for the forthcoming bridge; no caller uses
it yet, so normal startup behavior is unchanged.

Remaining implementation gates: socket I/O with deadlines and EINTR handling,
TCPUSB device-side bridge, libirecovery Android adapter/build recipe, worker
process ownership/readiness, and mode-specific EngineService startup. No
Recovery/DFU transition or APK build is claimed.

The native Recovery transport primitives now also include
`recovery_io.h`: deadline-based `poll()` readiness, complete send/receive
loops, EINTR/EAGAIN handling, EOF distinction, and `MSG_NOSIGNAL` on sends.
The socket tests cover a 64 KiB stream over a socketpair, read timeout, orderly
EOF, and a closed-peer send without process termination. The wire codec also
validates the 12-byte TCPUSB capability hello (magic, version, reserved field,
and maximum transaction size); this handshake is required by the pinned QEMU
TCPUSB device revision.

## Native implementation and CI state (2026-12-05)

The research branch now includes the native transport path:
- `recovery_wire.h`: explicit little-endian RPC/TCPUSB framing and capability validation.
- `recovery_io.h`: deadline-aware socket I/O with EINTR/EAGAIN handling and EOF distinction.
- `recovery_tcpusb.c/.h`: hello, signed frame handling, NAK retry, EP0 control stages,
  reset/enumdone settling, descriptor/configuration enumeration, and serial decoding.
- `recovery_bridge.c`: private RPC listener, loopback TCPUSB listener, operations 1–4,
  mode-driven query, 16 KiB bulk OUT chunking, and opaque bidirectional Restore handoff.
- `RecoveryBridge.kt`: worker-owned child process and readiness gate. It overrides
  `IRECV_QEMU_SOCKET` and `IT_USB_TCP` only for non-normal modes and restores the
  existing usbmuxd QEMU endpoint on shutdown.
- `EngineService.kt`: starts the Recovery service after the existing usbmuxd daemon
  and before `Native.start()`; non-normal startup fails closed if either service is
  unavailable. Normal mode retains the existing USB startup path.
- `build-mobile-android.py` and the Android APK workflow stage
  `libusb_recovery_bridge.so` alongside the existing native services.

The dedicated CI run `47537161651` completed successfully. It compiled and ran the
host tests, installed the pinned Android NDK, cross-compiled the bridge for Android
arm64/API 29, checked its ELF interpreter/dependencies, and syntax-checked the
mobile-services build recipe. Tests include full DFU enumeration, descriptor and
serial parsing, RPC control/bulk/reset, large bulk chunk boundaries, PID-driven
Restore handoff, and bidirectional byte-stream relay.

Still unverified: the complete APK packaging workflow, launching the APK on the
Android device, and an actual QEMU DFU-to-Recovery transition using the matching
7E18 iBSS. The upstream 5F138 test remains architecture evidence only; it is not
used as a substitute for the target firmware.

## Recovery entry gate correction (2026-12-05)

A source audit of the pinned libirecovery upload path confirmed that a genuine DFU-to-Recovery transition requires an iBSS upload after DFU enumeration. The current Android worker starts the SecureROM-backed USB transport but does not yet extract and upload the firmware-matched iBSS from the selected IPSW.

The previous `recovery` boot-mode value selected the same SecureROM/USB-attached machine path as `dfu`; it did not perform an iBSS upload and therefore could misleadingly leave the guest in DFU while reporting a Recovery start. This is now fail-closed:
- Android rejects a Recovery start before launching the USB bridge and reports the missing matching-iBSS uploader.
- The portable boot-argv layer independently rejects `IT_BOOT_MODE=recovery` with `LT_UNSUPPORTED`.
- A contract regression test asserts that normal and DFU may start without iBSS, while Recovery may not.

This deliberately does **not** claim Recovery is implemented. The remaining implementation is a firmware-aware iBSS extractor for the selected 7E18 IPSW plus a DFU uploader using the pinned libirecovery transfer semantics, followed by descriptor-confirmed PID 0x1281 / iBoot identity validation. DFU remains the only non-normal boot path currently allowed to start.

## DFU-to-Recovery implementation pass (2026-12-05)

The boot path now prepares a private N72 NOR pair for non-normal boot modes. It preserves the NOR data outside the upstream-proven image range and fills only `[0x8000, 0xfc000)` with `0xff`, matching the reference runner's SecureROM DFU setup. The writable NOR copy is separate from the normal device state, so the temporary boot mode does not overwrite the device's ordinary NOR state. A portable contract test checks both blanked bytes and the preserved boundary bytes.

Recovery now has a firmware-specific path:
- `N72IbsSExtractor` reads the selected BuildIdentity from the IPSW's `BuildManifest.plist`; it does not guess the iBSS filename.
- It requires board `n72ap`, product `iPod2,1`, iOS `3.1.3`, build `7E18`, and the pinned iBSS SHA-1 `6e4a1edc0316d03eb22da79c4690f9c9144bbf2b`.
- The Android build now compiles the pinned upstream libirecovery revision `93c117c29b1f6669bc4ceca8b84e1df06449fe33` as a private ARM64 executable. Only its USB transport boundary is patched to use the existing owner-only Recovery RPC socket; the upstream iBSS upload and DFU packet/CRC logic remain intact.
- On a Recovery request, the worker starts QEMU on the SecureROM path, queries the attached guest and checks CPID `0x8720` / product `iPod2,1` / DFU, uploads the extracted iBSS with `irecovery -f`, then waits for and checks the Recovery re-enumeration.

The APK workflow stages and validates `libirecovery_qemu.so` alongside the bridge. This is implementation and automated-build work, **not yet a claim of a successful runtime transition**: the next acceptance evidence must show the actual guest's DFU query, successful 7E18 upload, and subsequent PID `0x1281` / Recovery query. Until that run completes, treat the sequence as implemented but runtime-unverified.
