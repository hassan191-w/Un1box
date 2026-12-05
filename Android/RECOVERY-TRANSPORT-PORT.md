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

The TCPUSB packet header is six bytes: address u8, endpoint u8, flags u8, transfer length i16
(little-endian), followed by OUT data when applicable. A negative transfer result of -2 means
NAK/retry; other negative values are USB errors.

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
