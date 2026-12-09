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
length, a 1 GiB per-file safety ceiling and SHA-256. It cannot establish that
the files are from a real Nano 7G, belong to the same capture, or are accepted
by QEMU.
A generated manifest is not a boot result.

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
  --vnc 5
```

The upstream guide documents VNC display :5 (normally TCP port 5905). The
wrapper also supplies the default `nano7` machine and its private state/screen
directories. Use the exact wrapper and matching resume recipe from the same
upstream revision; do not combine command-line recipes from different commits.
This is an upstream command-line reference, not an Un1box launcher or a
supported Android build.

## Zero-device coldboot blocker

The upstream boot research records that a directly loadable RetailOS image
cannot be extracted from the examined update IPSW without the S5L8747 AES
keys; the live decrypted RAM capture is currently the usable source for that
working resume path. The update IPSW is therefore not enough to manufacture a
clean boot image. Un1box does not have those hardware keys or a verified
capture-free boot chain.

This is a technical blocker, not something the importer can fix by renaming
files or treating an update archive as RAM. Do not attempt to bypass firmware
encryption or claim that the IPSW alone is a complete bootable system. The
remaining legitimate routes are an upstream-supported capture-free boot
implementation, a lawfully supplied compatible capture package, or a
separately developed open system such as NanoOS (which is not Apple's
RetailOS).

## Licensing and integration gate

The NanoEmu repository currently has no root LICENSE file visible in its
public tree. Its README identifies QEMU as GPLv2 but that does not, by itself,
license NanoEmu's added machine sources, patches, scripts, or fixups for
redistribution. Therefore Un1box must not copy, vendor, or build-distribute
those files until the project owner supplies an explicit license or written
permission and all embedded third-party notices are reviewed.

A later adapter can invoke a separately installed, properly licensed
NanoEmu-compatible QEMU executable. It must keep the capture-resume profile
separate from the firmware-only coldboot profile and must not route Nano7
through the iPod touch/iPhone LightTouch boot recipes.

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
