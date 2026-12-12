# iPod touch 4G (N81) Recovery and DFU backend

Status: engineering boundary and acceptance contract; not a claim that Recovery or DFU boots today.

## Verified current path

- N81 (iPod4,1) is an A4 board; the current Un1box Android launch path selects KBoot.
- **Correction from the pinned QEMU source:** the A4 machine already has three mutually exclusive boot inputs: `kboot=`, `iboot=`, and `bootrom=`. `hw/arm/ipad1.c` requires exactly one. With `bootrom=`, it maps a 64 KiB A4 SecureROM at address 0 and resets the CPU to address 0; the `usb_cable` machine property is also modeled. Therefore it is inaccurate to say that the A4 QEMU machine has no BootROM entry path. What is still unproven is that the supplied N81 ROM and USB OTG model reach a real, correctly enumerated DFU state, and that Android can request/read that state.
- `Portable/src/Storage.cpp` classifies A4 as `BootFamily::A4`, marks only non-A4 families as requiring a BootROM, and emits `kboot=<base>/kboot.bin` for the KBoot strategy.
- `crates/lighttouch-firmware/src/kboot.rs` can construct a KBoot image with a raw HFS ramdisk as `md0` (the `rd=md0` boot argument and DeviceTree RAMDisk entry).
- The N81 Recovery ramdisk can be decrypted and its expected userspace files inventoried by `.github/workflows/kboot-recovery-ramdisk.yml`.
- The N81 10B500 catalog entry contains `LLB`, `iBSS`, `iBEC`, and `iBoot`, but no SecureROM/BootROM component. The IPSW catalog therefore cannot supply the `bootrom=` input; a separate verified N81 SecureROM source is still needed for a ROM-start DFU test.
- The Android engine ABI currently exposes normal runtime start/stop, guest requests, USB cable input and runtime diagnostics. It does not expose a typed guest boot-mode request or a backend-confirmed boot-mode readback.
- The qemu-ios public UI ABI in `qemu-ios-ui.h` exposes board/frame/input/snapshot and device telemetry APIs, but no Recovery/DFU transition or mode-readback API. The A4 machine's QOM boot properties are not yet exposed as a typed Android runtime operation.
- The existing N72/S5L8720 real-ROM DFU work is a separate boot architecture. It is not evidence that the A4/N81 machine has a SecureROM DFU implementation.

## Required implementation layers

### 1. KBoot Recovery (first)

1. Add a separately named Recovery boot artifact for N81, built from the same verified kernel, DeviceTree and decrypted RestoreRamDisk. Do not overwrite the normal `kboot.bin`.
2. Extend the QEMU A4 machine/boot path to accept that Recovery artifact and enter it through the same KBoot handoff, with an explicit mode value that the machine can report back.
3. Confirm the Recovery userspace reaches its expected launch path and stays alive; a valid HFS image or a generated KBoot bundle alone is not acceptance.
4. Add a runtime ABI readback that reports the active mode from the engine, not from a UI preference or cable state.
5. Only then enable N81 Recovery capability in Android.

### 2. DFU (separate project milestone)

1. Wire the existing A4 `bootrom=` machine path into an explicit N81 boot configuration, using a verified 64 KiB N81/S5L8930 SecureROM image where legally available. Do not substitute another board's ROM or infer it from a restore IPSW.
2. Verify that the modeled S5L8930 USB OTG controller and that ROM actually enter DFU and enumerate the expected N81 identity. The existence of the `bootrom=` property alone is not proof.
3. Add an engine-owned DFU transition and readback, exposed through the portable/JNI runtime API. USB attachment is only a cable event and cannot establish DFU.
4. Validate observed USB descriptors and device identity, then validate a real transition from DFU to the next boot stage and Recovery enumeration.
5. Only then enable N81 DFU capability in Android.

## Acceptance gates

- Normal N81 startup remains unchanged and reaches the existing iOS home-screen test.
- Recovery boot is selected through an engine-owned request, not a UI flag.
- Recovery readback is derived from the running guest/engine state and is cleared on reset, stop, failed boot and stale session.
- USB attached without a matching engine observation remains `WAITING_FOR_DEVICE`.
- DFU is accepted only when the modeled N81 boot ROM actually enumerates the expected DFU interface and the engine reports that mode.
- Tests cover normal, Recovery, DFU, failed transition, stale observation, reset and cable detach.
- Android capability flags remain false until the relevant end-to-end gate passes.

## Recovery bundle CI extension

The Recovery workflow now invokes `firmwarekit kboot` with the decrypted N81 kernel/DeviceTree and the actual decrypted RestoreRamDisk, using a deterministic synthetic N81 identity. It validates the `K48KBOOT` trailer, physical-address bounds, and `rd=md0` boot argument, then deletes the generated firmware bundle and uploads only a metadata/hash report. This is an image-construction check, not a QEMU runtime boot test.

## Current verified result

The N81 KBoot ramdisk-image layout test and the Recovery ramdisk/userspace inspection workflow passed in GitHub Actions run 49016323482. This proves the tested image layout and that the decrypted ramdisk contains the required files. It does not prove a Recovery boot, a DFU boot, a USB Recovery protocol, or a firmware restore.

## Pinned QEMU source evidence

The Android/guest build currently pins qemu-ios commit `1955aea6930119c34b968c0596dc3cd72d67e839`. In that revision, `hw/arm/ipad1.c`:

- rejects configurations unless exactly one of `iboot=`, `bootrom=`, or `kboot=` is set;
- maps the supplied SecureROM only when its size is exactly `0x10000` bytes, at address zero;
- on reset, sets the CPU PC to zero when `bootrom_path` is selected;
- separately exposes the A4 `usb_cable` property.

Source: https://github.com/KlugKlugTG/qemu-ios/blob/1955aea6930119c34b968c0596dc3cd72d67e839/hw/arm/ipad1.c

This narrows the remaining work: Recovery ramdisk boot can be tested as a separate KBoot artifact; DFU needs a verified N81 SecureROM boot plus actual USB enumeration and an engine-owned mode report. Neither is currently enabled in Android.
