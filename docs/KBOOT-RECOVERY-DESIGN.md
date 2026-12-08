# KBoot Recovery for the virtual iPod touch 3G / 4G

## Goal

Provide a second, genuinely booted guest environment for the virtual devices, without using a physical Apple USB device and without pretending that the existing normal-boot image is Recovery.

Targets:

- iPod touch 3G (N18AP), iOS 5.1.1 / build 9B206
- iPod touch 4G (N81AP), iOS 6.1.3 / build 10B329
- iPod touch 4G (N81AP), iOS 6.1.6 / build 10B500

## What already exists

- The A4/S5L8920/S5L8930 guest boot route uses `kboot.bin` as the QEMU machine's `kboot=` image.
- `crates/lighttouch-firmware/src/kboot.rs` can build a KBoot image with a raw HFS RAM disk. It adds the `md0` RAMDisk device-tree data and the `rd=md0` boot argument.
- The normal guest route in `Portable/src/Storage.cpp` currently selects `kboot.bin` for these boards.
- The current native boot-mode admission intentionally rejects Recovery for N18/N81. That rejection must remain until a recovery image is prepared and validated.

## Required implementation

1. Add a firmware-preparation output for each supported target, separate from normal `kboot.bin`:
   - `kboot-recovery.bin`: KBoot image built with the matching Recovery HFS image as its RAM disk.
   - `recovery.dmg` (or a documented raw HFS equivalent): the guest Recovery root filesystem.
2. Record both outputs and their hashes in the device preparation lock/manifest. Do not silently reuse the normal system volume as a Recovery image.
3. Extend the KBoot boot route so `IT_BOOT_MODE=recovery` selects `kboot-recovery.bin`, while normal boot continues to select `kboot.bin`.
4. For this KBoot Recovery route, do not start the physical-device Recovery USB bridge or run the N72/K48 iBoot/iBSS handoff. It is a guest-local RAM-disk boot.
5. Keep DFU unsupported for N18/N81 unless a separate, verified SecureROM/DFU machine route is implemented.
6. Add unit tests for target/build admission, required recovery assets, selection of the recovery KBoot image, and preservation of the normal boot route.
7. Show Recovery as available in the UI only after the preparation manifest contains both validated artifacts. Otherwise show it as unavailable with a clear reason.

## Important distinction

This is a KBoot-launched guest Recovery environment. It is not the same boot chain as Apple's physical BootROM -> LLB/iBoot -> USB Recovery mode, and it must not be labelled as a verified hardware Recovery handoff. The UI can call it **KBoot Recovery** to keep that distinction clear.

## Current status

Design documented only. The KBoot builder has RAM-disk support, but the project does not yet produce a matching Recovery root filesystem or a `kboot-recovery.bin` for these three targets. Therefore N18/N81 Recovery must remain disabled until those assets and the guest boot are tested.
