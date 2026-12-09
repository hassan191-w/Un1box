# Nano 7G firmware: what is actually available

This note separates complete RetailOS inputs from small recovery/DFU payloads. A file with an IPSW extension is not automatically a complete bootable Nano operating system image.

## Findings

### 1. NanoEmu does not distribute Apple firmware

The upstream NanoEmu README explicitly says no Apple firmware is included. Its current getting-started instructions require an iPod nano 7G capable of running homebrew and captured device-memory files:

- `ram-full.bin`
- `iram.bin`
- `overlay.bin`
- `torn-map.bin`

The disk image and resource image are optional for that documented resume path. The README explicitly lists booting without a device capture as still in progress. See: https://github.com/tenspav/NanoEmu

### 2. The publicly indexed 1249/124A recovery IPSWs are not a RetailOS package

The Apple Wiki recovery-firmware table lists these tiny DFU recovery images:

| Nano 7G revision | Recovery image | Listed size |
| --- | --- | ---: |
| Initial (2012) | `x12490000_Recovery.ipsw` | 689,191 bytes |
| Rev A | `x124a0000_Recovery.ipsw` | 689,195 bytes |

These are recovery/DFU payloads. Their small size and recovery role mean they must not be treated as the full RetailOS filesystem, boot assets, or a complete emulator firmware bundle. They may be useful later for studying the restore/DFU path only. Reference: https://theapplewiki.com/wiki/Recovery_Firmware

### 3. Apple's supported restore workflow is device-connected

Apple's iPod nano guide describes updating/restoring through iTunes with the iPod connected. It does not provide a standalone Nano 7G emulator firmware download or a public firmware manifest. Reference: https://cdsassets.apple.com/live/6GJYWVAV/user/ma1624_ipod_nano_2015_user_guide.pdf

## Decision for Un1box

Do not add a guessed download URL, do not label a recovery IPSW as RetailOS, and do not silently substitute captured RAM/IRAM state for a cold boot.

The firmware intake should be implemented as a local import and verification path first:

1. Let the user select a file or archive they already have the right to use.
2. Identify the file by content, not filename extension alone.
3. Record size and SHA-256, and classify it as recovery payload, boot ROM, OS/resource image, disk image, or unknown.
4. Reject a recovery-only payload as a complete RetailOS boot package.
5. Keep all imported Apple firmware outside the Git repository and CI artifacts.
6. Enable automatic downloads only after a complete, verifiable, legitimate source and manifest are identified.

## What is still missing for a no-device boot

A complete, documented set of public Nano 7G RetailOS boot inputs has not been established by this research. NanoEmu's current README says capture-free boot is still in progress. Until a reproducible cold-boot input set exists, Un1box can build the importer, file classifier, memory/device model and test harness, but cannot honestly promise a firmware-only RetailOS boot.

## References

- NanoEmu README: https://github.com/tenspav/NanoEmu
- Recovery firmware table: https://theapplewiki.com/wiki/Recovery_Firmware
- Apple iPod nano user guide: https://cdsassets.apple.com/live/6GJYWVAV/user/ma1624_ipod_nano_2015_user_guide.pdf


## Related acquisition catalog

See [NANO7_COMPONENT_CATALOG.md](NANO7_COMPONENT_CATALOG.md) for the checked firmware release catalogue, recovery/DFU distinctions, upstream project/license status, and the proposed Un1box integration sequence.
