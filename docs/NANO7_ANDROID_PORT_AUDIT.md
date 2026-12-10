# Nano7 Android Port Audit

Status: architecture audit only. This document deliberately does not claim an Android Nano7 build or a bootable iPod image.

## Verified repository boundary

The Android application currently builds its native frontend from `Android/app/src/main/cpp/CMakeLists.txt`. That target links:

- `lighttouch_runtime` from `Portable/`;
- the app JNI frontend (`libun1box_jni.so`);
- a separately-built Android engine closure containing `libqemu-arm.so` and its dependencies.

The engine recipe is in `scripts/build.sh` (`build_android_engine`). It cross-compiles the repository's configured `QEMU_IOS` source tree with the NDK and Android dependency prefix, then runs the repository's `contrib/portable/make-shared.py` helper to create the in-process shared engine. The Android APK workflow uses this same engine build path.

## Verified NanoEmu boundary

NanoEmu pins QEMU 9.1.2 and installs its custom `nano7` machine into that QEMU source tree. Its current build script configures a host `qemu-system-arm` executable, disables SDL outside macOS, and builds the command-line emulator. The README documents Linux source builds, but its packaged application is macOS-oriented.

The Nano7 machine is not a board implementation for the current LightTouch portable runtime. It uses QEMU machine/peripheral APIs directly and has its own boot, NAND, input, display and audio models. The existing Nano7 Linux smoke workflow proves only that the host QEMU executable builds and lists the `nano7` machine.

## Why the existing Android APK workflow cannot be reused as-is

1. It builds a different QEMU source tree (`QEMU_IOS`) and a specific in-process shared-library ABI.
2. NanoEmu's build script does not generate that shared-library ABI or the repository's portable engine manifest.
3. NanoEmu's macOS UI integration is not an Android UI. A headless Android build would still need an explicit display/input/audio bridge.
4. The existing Android JNI frontend assumes LightTouch's `lt_runtime` / `lt_device` lifecycle. It cannot safely pass a Nano7 QEMU machine through the existing iPod touch firmware preparation or Recovery paths.
5. A successful Android cross-build would prove only that the ARM64 executable/library loads. It would not prove that RetailOS boots.

## Integration route

Keep Nano7 isolated from the iPod touch engine and introduce a separate Android Nano7 backend.

### Stage A — source and build contract

- Pin the NanoEmu QEMU base revision and machine-source revision independently.
- Complete a file-by-file license and dependency audit before copying any machine code into Un1box. Preserve original notices and publish corresponding source for any distributed GPL binary.
- Add an Android/arm64 build recipe that uses the Android NDK and Android-built GLib/Pixman dependencies. Do not use host glibc libraries in an Android artifact.
- First produce a headless ARM64 `qemu-system-arm` executable with the `nano7` machine. Keep SDL disabled.

### Stage B — Android process and presentation bridge

- Run the Nano7 executable as a dedicated app-owned process, not through the existing LightTouch `lt_device` API.
- Use a private loopback-only display/input transport (initially a local RFB/VNC endpoint, or a purpose-built socket protocol). Do not expose a listening server to the network.
- Add explicit lifecycle handling: start, stop, pause, resume, process-death cleanup and bounded logs.
- Map touch and the Nano7 physical controls to the machine's input interface.
- Add storage quotas and safe file selection for user-provided firmware/capture inputs.

### Stage C — UI and validation

- Add a Nano7-specific device entry that cannot accidentally select iPod touch firmware recipes.
- Validate machine startup, framebuffer updates, touch/button input, audio, reset and shutdown using synthetic test images first.
- Publish an APK only after the ARM64 backend is packaged and an on-device smoke test passes.

### Stage D — RetailOS execution

NanoEmu's own documentation says its supported RetailOS workflow requires a compatible device capture (RAM, IRAM, overlay, torn map and matching CPU context/fixups). Capture-free boot remains work in progress. The public firmware update IPSW is not a substitute for those runtime snapshots. The app must report missing inputs clearly and must not label a firmware import as a successful boot.

## Current verified milestone

- Linux x86_64 QEMU build with `nano7` machine: passed in GitHub Actions run [48389357015](https://github.com/hassan191-w/Un1box/actions/runs/48389357015).
- Android ARM64 Nano7 executable: not built.
- Nano7 Android APK: not built.
- RetailOS boot: not demonstrated.

## Next implementation gate

Do not wire Nano7 into the current JNI runtime until Stage A has a reproducible Android ARM64 build and a tested launch contract. This avoids destabilizing the existing iPod touch devices and avoids shipping a UI-only Nano7 placeholder.
