# Nano 7G capture-resume bridge: integration contract

## Current evidence

The upstream NanoEmu README and emulator guide describe a working `nano7`
QEMU machine and a real RetailOS session resumed from a device memory capture.
This is not a firmware-only cold boot. The documented capture contains:

- `ram-full.bin`
- `iram.bin`
- `overlay.bin`
- `torn-map.bin`

The documented launcher also consumes a matching CPU context file and an
OS-resume poke file. Optional user data includes `ipod-disk.dd` and
`rsrc.img1`. The CPU context and poke recipe must match the selected capture;
do not mix files from different snapshots.

## Local preparation

Run the validator from the repository root:

```sh
python3 Portable/tools/validate_nano7_capture.py \
  --snapshot /path/to/private/snapshot \
  --ctx /path/to/matching/snap6-ctx.bin \
  --os-poke-file /path/to/matching/snap6-resume.poke \
  --output /path/to/private/nano7-capture-manifest.json
```

Optional disk and resource files can be supplied with `--disk` and
`--resources`. The tool records local absolute paths, byte lengths and
SHA-256 hashes. It never copies the capture bytes. The manifest is private
because it contains local filesystem paths and fingerprints of device data.

The validator requires all four snapshot files plus a matching CPU context and
OS-resume poke file. It checks file presence, regular-file status, nonzero
length, a 1 GiB per-file safety ceiling and SHA-256. It also emits a
`launch_argv` array for the documented upstream snap6 profile. A future
native launcher must pass this array directly to a process API; it must never
join the values into a shell command. The validator cannot establish that the
files are from a real Nano 7G, belong to the same capture, or are accepted by
QEMU. A generated manifest is not a boot result.

## Upstream QEMU invocation reference

Build the upstream project separately, then use its `emulator/run.sh` wrapper.
The wrapper translates the capture options into the custom `nano7` machine
properties; passing these wrapper-only flags directly to `qemu-system-arm`
is not equivalent.

```sh
cd /path/to/NanoEmu/emulator
./run.sh \
  --ramfull /path/to/ram-full.bin \
  --iram /path/to/iram.bin \
  --ctx /path/to/matching-context.bin \
  --overlay /path/to/overlay.bin \
  --os-poke-file /path/to/matching-resume.poke \
  --torn-map /path/to/torn-map.bin \
  --nand-miss oracle \
  --vnc 5 \
  -M nano7,mmu=0x08b28000,torn-ignore-pc=0x093d2a80:0x093d4100
```

The upstream guide documents VNC display :5 (normally TCP port 5905). The
wrapper also supplies the default `nano7` machine and its private state/screen
directories. Use the exact wrapper and matching resume recipe from the same
upstream revision; do not combine command-line recipes from different commits.
This is an upstream command-line reference, not an Un1box launcher or a
supported Android build.

## Local QEMU build on Android / Termux

Un1box now includes a Termux helper that clones a pinned NanoEmu revision
into the user's private cache and invokes its upstream QEMU build script:

```sh
bash Portable/tools/build_nano7_qemu_termux.sh
```

It installs the required Termux packages, limits the build to one job by
default (safer for phones with limited RAM), and checks that the resulting QEMU binary lists the `nano7` machine.
Set `NANO7_BUILD_JOBS=1` before running if memory is tight. The helper
requires at least 5 GiB free storage and does not download firmware or
device-capture data. It restores the upstream pkg-config wrapper after the
build. This is a build helper only: it does not launch RetailOS, build the
Un1box Android APK, or prove Android compatibility. The first real Termux
build still needs to be run on the target phone.

## Zero-device coldboot blocker

The upstream research has advanced beyond the early "IPSW is not enough"
summary, but it still does not establish a reproducible clean boot. Its own
cold-boot checklist identifies several missing pieces: the original LLB
bootloader is not recovered from the live RAM snapshots, the cold-start UEFI
image is only partially reconstructed, and NAND/FTL startup from a clean disk
is not complete. The working RetailOS session described by NanoEmu is resumed
from a live device memory capture, not loaded from the public update IPSW.

The research also documents that the hardware GID/UID keys cannot be read
directly by software and that the faithful boot chain needs valid decrypted
boot components plus matching storage state. Un1box does not have a complete,
verified set of those inputs or a capture-free boot implementation. The
public NanoEmu releases list macOS application packages; the README still
requires a compatible iPod to create the memory capture. Its public repository
does include some matching resume fixup files, but not the private RAM dump
needed to run them.

Do not treat `--stub`, `--os`, or `--os-entry` as proof of a complete cold
boot: they are emulator entry/preload modes, not a substitute for the missing
boot chain and clean NAND state. Do not patch around firmware authentication
or claim that an IPSW alone is a complete bootable system. The viable routes
are an upstream-supported capture-free implementation, a lawfully supplied
compatible capture package, or a separately developed open guest such as
NanoOS (which is not Apple's RetailOS).

## Licensing and integration gate

NanoEmu has no root LICENSE file in its current public tree, so the repository
as a whole must not be copied or redistributed as one licensed package.
However, a spot audit of the machine implementation found explicit
`SPDX-License-Identifier: GPL-2.0-or-later` headers in selected files,
including `nano7.c`, `nano7_fmc.c`, `nano7_vic.c`, `nano7_timer.c`,
`nano7_lcd.c`, `nano7_touch.c`, `nano7_diskfs.c`, `nano7_aes.c`,
`nano7_btuart.c`, `nano7_mbx.c`, `nano7_mbxr.c` and
`nano7_unimpl.c`. Those individual files may be candidates for a separately
attributed GPL-2.0-or-later integration, subject to auditing every included
source/header and its dependencies.

The build scripts and QEMU patch files checked during this review did not show
an SPDX identifier. Do not copy those scripts or patches until their terms are
clarified. The bundled NanoSync app has its own GPL-3.0 license and third-party
notices; it is not needed for the core emulator and must remain a separate
licensing decision.

Before importing any code, complete a file-by-file license inventory, preserve
copyright/SPDX headers, include applicable notices, and keep the GPL QEMU
engine as a clearly separated component. This is not legal advice, and the
absence of a root LICENSE must not be treated as blanket permission.

## Acceptance gates

1. Capture validator passes with user-owned files and rejects missing, empty,
   symlinked, or oversized required inputs.
2. Exact upstream QEMU revision and license/permission are recorded.
3. QEMU build succeeds for the target platform (Android is not covered by the
   upstream Linux/macOS build script).
4. A matching capture/context/poke set launches the `nano7` machine.
5. A real RetailOS frame and interactive input are observed through a supported
   frontend; command exit alone is not acceptance.
6. Coldboot remains a separate research goal and is not inferred from a
   successful capture-resume session.

Never place user captures, disk images, CPU contexts, or private resume files
in the public repository or GitHub Actions artifacts.

## GitHub Actions build check

The `.github/workflows/nano7-qemu-linux-smoke.yml` workflow builds the pinned
NanoEmu/QEMU tree on a GitHub-hosted Ubuntu x86_64 runner and verifies that
`qemu-system-arm -machine help` lists `nano7`. It uploads only the short
machine-list and version evidence; it does not publish the emulator binary.
This is deliberately a Linux build smoke test, not an Android/Termux binary
or an APK. The Android ARM64 port still needs a separate NDK/Bionic build
configuration and validation on an Android runtime. Do not use the Linux
runner output as an Android executable.
