# iPod touch 4G (N81) Recovery and DFU backend

Status: engineering boundary and acceptance contract; not a claim that Recovery or DFU boots today.

## Verified current path

- N81 (iPod4,1) is an A4 board and currently uses the KBoot path.
- `Portable/src/Storage.cpp` classifies A4 as `BootFamily::A4`, marks only non-A4 families as requiring a BootROM, and emits `kboot=<base>/kboot.bin` for the KBoot strategy.
- `crates/lighttouch-firmware/src/kboot.rs` can construct a KBoot image with a raw HFS ramdisk as `md0` (the `rd=md0` boot argument and DeviceTree RAMDisk entry).
- The N81 Recovery ramdisk can be decrypted and its expected userspace files inventoried by `.github/workflows/kboot-recovery-ramdisk.yml`.
- The Android engine ABI currently exposes normal runtime start/stop, guest requests, USB cable input and runtime diagnostics. It does not expose a typed guest boot-mode request or a backend-confirmed boot-mode readback.
- The qemu-ios public UI ABI in `qemu-ios-ui.h` exposes board/frame/input/snapshot and device telemetry APIs, but no Recovery/DFU transition or mode-readback API.
- The existing N72/S5L8720 real-ROM DFU work is a separate boot architecture. It is not evidence that the A4/N81 machine has a SecureROM DFU implementation.

## Required implementation layers

### 1. KBoot Recovery (first)

1. Add a separately named Recovery boot artifact for N81, built from the same verified kernel, DeviceTree and decrypted RestoreRamDisk. Do not overwrite the normal `kboot.bin`.
2. Extend the QEMU A4 machine/boot path to accept that Recovery artifact and enter it through the same KBoot handoff, with an explicit mode value that the machine can report back.
3. Confirm the Recovery userspace reaches its expected launch path and stays alive; a valid HFS image or a generated KBoot bundle alone is not acceptance.
4. Add a runtime ABI readback that reports the active mode from the engine, not from a UI preference or cable state.
5. Only then enable N81 Recovery capability in Android.

### 2. DFU (separate project milestone)

1. Implement the N81/S5L8930 early boot/USB path in qemu-ios. The existing A4 KBoot route currently bypasses this stage.
2. Model the correct immutable SoC/BootROM identity and DFU USB enumeration for N81.
3. Add an engine-owned DFU transition and readback. USB attachment is only a cable event and cannot establish DFU.
4. Validate the observed USB descriptors and device identity, then validate a real transition from DFU to the next boot stage and Recovery enumeration.
5. Only then enable N81 DFU capability in Android.

## Acceptance gates

- Normal N81 startup remains unchanged and reaches the existing iOS home-screen test.
- Recovery boot is selected through an engine-owned request, not a UI flag.
- Recovery readback is derived from the running guest/engine state and is cleared on reset, stop, failed boot and stale session.
- USB attached without a matching engine observation remains `WAITING_FOR_DEVICE`.
- DFU is accepted only when the modeled N81 boot ROM actually enumerates the expected DFU interface and the engine reports that mode.
- Tests cover normal, Recovery, DFU, failed transition, stale observation, reset and cable detach.
- Android capability flags remain false until the relevant end-to-end gate passes.

## Current verified result

The N81 KBoot ramdisk-image layout test and the Recovery ramdisk/userspace inspection workflow passed in GitHub Actions run 49016323482. This proves the tested image layout and that the decrypted ramdisk contains the required files. It does not prove a Recovery boot, a DFU boot, a USB Recovery protocol, or a firmware restore.
