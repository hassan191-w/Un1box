# Nano 7G zero-device boot: engineering audit

Status: research integration only. No Nano 7G guest has been booted by Un1box, and no Android APK or boot test is claimed by this document.

## Decision

Build a separate Nano 7G machine backend. Do not route this device through the existing N72/K48 iBoot recovery path: Nano 7G is an S5L8747-class platform with its own boot ROM, memory map, storage controller, display, touch, and RetailOS boot chain.

The target is a cold boot from user-supplied, legally obtained firmware files and a newly generated virtual disk, with no RAM/IRAM/CPU-context snapshot from a physical Nano. A cold boot must reach the actual RetailOS home screen and accept touch input before it is called supported.

## What the upstream research actually establishes

The public `tenspav/NanoEmu` repository contains a QEMU 9.1.2 machine implementation for Nano 7G and extensive S5L8747 reverse-engineering notes. It is useful as a technical reference, but it is not currently a drop-in Android engine:

- Its `emulator/build.sh` downloads and patches QEMU 9.1.2, configures `arm-softmmu`, disables OpenGL and SDL on non-macOS hosts, and builds `qemu-system-arm`. It does not provide an Android/NDK build recipe.
- The machine currently declares Cortex-A7 as a stand-in for the Nano's Cortex-A5.
- The repository API reports no declared license. Do not vendor, copy, or link its source into Un1box until the author clarifies licensing.
- Its normal run script defaults to a BootROM image and has optional OS/IRAM/context/overlay inputs. The most advanced working paths described in `emulator/boot-progress.md` still rely on captured RAM/IRAM state and report unfinished boot blockers.

## Important correction: “zero-device” is not yet demonstrated

The upstream `docs/research/coldboot-zero-device.md` proposes bypassing parts of the ROM/UEFI validation and using a synthetic reset stub. However, its own required file set includes:

- `snap6/ram-full.bin` (captured live DRAM containing relocated UEFI runtime modules);
- `snap6/iram.bin` (captured IRAM state);
- `reserved.bin` and `ipod-disk.dd` (images derived from an existing device state);
- a patched `vrom0.bin`.

Therefore that document is a promising reconstruction route, but it does **not** yet prove a clean, no-device cold boot from public firmware alone. The separate `coldboot-plan.md` still lists unresolved cold LLB/UEFI/FTL work. Treat both as research hypotheses until a reproducible test starts from reset with no capture files present.

## Un1box integration boundary

Un1box's Android app currently loads `un1box_jni` in its dedicated `:engine` process. Its native build links the existing LightTouch runtime and its own QEMU engine closure through `Android/app/src/main/cpp/CMakeLists.txt`. Keep that path unchanged.

Add Nano 7G as an independent backend with these boundaries:

1. **Firmware intake** — import a user-selected IPSW or documented public firmware package; inspect its manifest and hashes; never bundle Apple firmware or device dumps in GitHub Actions.
2. **Cold-boot packer** — derive a clean virtual NAND/disk layout from firmware components and generated blank storage. Reject capture-only inputs in the no-device profile.
3. **Nano7 machine** — implement the S5L8747 reset/ROM/CPU/memory/peripheral model behind a separate native target. Do not reuse N72 iBoot state or its recovery transport.
4. **Display/input bridge** — expose Nano LCD frames and touch/button events through a Nano-specific interface; adapt to Un1box's existing display lease only at the app boundary.
5. **Persistence** — keep each Nano virtual disk separate from existing iOS guest libraries and writable device records.
6. **Compatibility profiles** — distinguish stock RetailOS, homebrew apps, and community modifications. Each modification must declare its required RetailOS build and dependencies.

## Milestones and acceptance gates

### N0 — Source and licensing gate
- Obtain explicit licensing information from NanoEmu's author before source reuse.
- Record upstream commit SHA and exact files reviewed.
- No upstream code is copied before this gate passes.

### N1 — Reproducible host cold-boot harness
- Add a clean-room test harness for the proposed reset-to-RetailOS path.
- Test with an empty capture directory and fail if any RAM/IRAM/context/overlay snapshot is opened.
- Start from reset, not a saved QEMU state.
- Capture serial/MMIO trace and a machine-readable stage result.

### N2 — Firmware-only boot inputs
- Identify which files can be reconstructed from a publicly available IPSW/firmware package.
- Generate blank NAND and disk images deterministically.
- Keep keys/secret material out of source control; do not assume a public IPSW supplies device-unique GID material.
- If an unavoidable step needs a physical-device secret or capture, mark the path as not zero-device rather than silently substituting a snapshot.

### N3 — Boot-chain completion
- Complete reset/BootROM handoff, UEFI/BDS loading, RetailOS entry, storage initialization, and home-screen startup.
- A successful CPU jump or a static screenshot is not sufficient.
- Verify the guest is alive by touch interaction and a guest-side state change.

### N4 — Android ARM64 backend
- Port/build the independent machine for Android NDK and integrate it as a separate native target.
- Confirm compatibility with the app's minSdk 29 and Android 11.
- Measure memory, CPU use, frame pacing, suspend/resume, and clean shutdown on low-memory ARM64 devices.
- Do not ship it in the normal APK until the host harness and device acceptance tests pass.

### N5 — Community modifications
- Add a compatibility manifest per modification: source URL, license, target RetailOS build, required files, install method, and test result.
- Support only modifications that can be installed into the emulator's virtual disk without requiring an actual Nano.
- Never describe an untested patch or alternative OS as working.

## First implementation task

The first code change should be a host-side cold-boot test harness around a Nano7 machine target, with an explicit `--no-capture` mode that rejects `ram-full`, `iram`, `ctx`, and `overlay` inputs. It must produce a reproducible failure trace until the full cold path works. This is more useful than adding a Nano device tile or importing the desktop launcher before the boot chain is real.

## Current result

- Research and integration boundary documented.
- No Nano engine source imported.
- No Android build produced.
- No firmware bundled.
- No clean cold boot or community modification boot verified.
