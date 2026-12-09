# iPod nano 7G emulator integration plan

## Goal

Add an independent iPod nano 7G machine to Un1box. It must not be represented as an iPod touch, and it must not change existing iPhone/iPod touch boot paths.

The target is the 2012 iPod nano 7G platform (S5L8747-class, ARMv7-A, one CPU, 64 MiB DRAM, 256 KiB IRAM, 240x432 display). The initial engineering target is a reproducible RetailOS boot in the Android app. Additional operating systems are separate compatibility targets and must be demonstrated individually.

## Upstream research baseline

Candidate reference implementation: https://github.com/tenspav/NanoEmu

Observed upstream facts (checked 2026-12-09):

- NanoEmu is based on QEMU 9.1.2 and adds a dedicated `nano7` machine.
- The machine models an S5L8747-class SoC and uses Cortex-A7 as a temporary TCG CPU stand-in for Cortex-A5.
- It models 64 MiB DRAM at `0x08000000`, 256 KiB VROM at `0x20000000`, and 256 KiB IRAM at `0x22000000`.
- Its current RetailOS run path resumes from a physical-device memory capture (RAM/IRAM/overlay/context and related state). The upstream README says booting without a device capture is still in progress.
- The upstream build script configures an ARM softmmu QEMU binary, disables KVM, and currently builds a desktop-oriented launcher. This is not yet an Android-ready engine integration.
- NanoEmu does not currently establish that generic iOS 1–10 IPSW images or watchOS images can boot on the nano7 machine.

## Integration constraints

1. Keep the nano7 machine isolated from Un1box's existing iOS device machine definitions and device catalog.
2. Do not route nano7 through the existing N72/K48 iBoot Recovery bridge. It is a different SoC and boot model.
3. Do not bundle Apple firmware, boot ROM dumps, NAND images, RAM captures, or copyrighted OS images in the repository or CI artifacts.
4. Support user-supplied device captures/images only where the user has the legal right to use them.
5. A system/version must be labelled supported only after an automated boot smoke test and a manual input/display check. A UI mock or candidate image is not a boot test.

## Proposed milestones

### M0 — source and license audit
- Pin an exact NanoEmu source commit and record its license for every imported file.
- Identify QEMU 9.1.2 patch delta and all dependencies required for Android ARM64.
- Confirm the upstream capture format and whether any binary data is required to reproduce the current boot.

### M1 — standalone Android engine prototype
- Build the nano7 QEMU machine for Android ARM64 independently of the current Un1box QEMU engine.
- Start with a diagnostic machine that boots a harmless test payload and exposes a framebuffer/input path.
- Verify CPU execution, timers, interrupt controller, memory map, display and touch independently.
- Do not add a selectable end-user device entry until this prototype passes.

### M2 — RetailOS capture import
- Add an import flow for a user's own nano7 capture.
- Validate required files, sizes, format version and hashes before launch.
- Keep capture data in app-private storage and never upload it to CI.
- Boot to the captured RetailOS state, then verify touch, buttons and display.

### M3 — clean boot research
- Investigate the nano7 BootROM/DFU and NAND boot chain so a device can boot without a RAM snapshot.
- Treat this as a separate milestone; the existing snapshot resume path is not a clean boot implementation.

### M4 — additional operating systems
- Test each OS image independently against the nano7 CPU, memory, boot chain and peripheral models.
- watchOS and modified iOS ports are experimental targets, not assumed compatible because a UI or video exists.
- Publish a compatibility row only after a repeatable boot test.

## Current status

Planning and source inspection only. No nano7 code has been imported into Un1box, no Android build has been produced, and no OS has been boot-tested in Un1box.
