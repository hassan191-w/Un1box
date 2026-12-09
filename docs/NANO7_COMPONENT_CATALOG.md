# Nano 7G component acquisition and integration catalog

This catalog records upstream projects and firmware inputs for the isolated Un1box Nano 7G backend. It is an acquisition manifest, not a claim that the emulator already boots.

## Firmware releases

The following complete update packages are listed in the community firmware catalogue with sizes and SHA-256 hashes. Download only from the official Apple CDN URLs recorded there; verify the complete hash before extraction. Keep downloaded Apple firmware outside this repository and outside CI artifacts.

| Release | Model family | Build | Size (bytes) | SHA-256 |
|---|---|---|---:|---|
| 1.0.3 | Initial 2012 | 37A30172 | 117956158 | c34b5cb555a519f41780789e995cc74699f29432cbc2ea24a1ed9f6e3c3357d0 |
| 1.0.4 | Initial 2012 | 37A40005 | 117989754 | cf26fb17fa37b685b9ac1d8faa7aab3705e1fe04ff6f63758611f0dce87413cf |
| 1.1.1 | Rev A 2015 | 39A00025 | 121168156 | c83b816633f0b85d88f66a8339d807ea159cc103f80a97dcc09e1516886e9620 |
| 1.1.2 | Rev A 2015 | 39A10023 | 121168449 | 960d570aa073f278f21b2c99d1aa3601ef136539353492b71cc71f462870a252 |

Catalogue and CDN URLs: https://github.com/siggifly/ipod-emulator/blob/main/docs/firmware-catalogue.md

The 1.1.2 Apple CDN URL is:
https://secure-appldnld.apple.com/ipod/sbml/osx/bundles/031-59796-20160525-8E6A5D46-21FF-11E6-89D1-C5D3662719FC/iPod_1.1.2_39A10023.ipsw

## Recovery and DFU

The Apple Wiki recovery table lists separate small recovery IPSWs:
- Initial Nano 7G: x12490000_Recovery.ipsw, 689191 bytes, PID 0x1249.
- Rev A: x124a0000_Recovery.ipsw, 689195 bytes, PID 0x124A.

These are recovery/DFU payloads, not RetailOS firmware. They belong in a separate recovery test path and must never satisfy the RetailOS boot-input requirement by themselves.
Reference: https://theapplewiki.com/wiki/Recovery_Firmware

## Upstream project inventory

| Project | Relevant material | License status checked | Un1box decision |
|---|---|---|---|
| https://github.com/tenspav/NanoEmu | QEMU nano7 machine, memory/peripheral model, NanoGL, probe tools, firmware resource extraction, boot research | No root LICENSE file found during this check; README credits dependencies but does not grant a clear project-wide license | Study interfaces and research; do not vendor source until license is clarified |
| https://github.com/nfzerox/NanoApps | Firmware build tooling, MSE tooling, homebrew apps, release IPSWs and disk archive | MIT LICENSE present; bundled third-party notices also present | Reuse eligible code with full notices; treat Apple firmware and release payloads separately |
| https://github.com/olievans123/nano7-untethered | Loader artifacts, homebrew tooling and stock firmware build script | No root LICENSE file found during this check | Do not copy code/artifacts into Un1box until license and redistribution rights are clarified |
| https://github.com/j-w-i/NanoOS | Bare-metal ARM kernel, drivers, DevMode, game loader and NanoEmu regression path | No root LICENSE file found during this check | Research only until license is clarified; its documented emulator regression still depends on NanoEmu and snap6 capture inputs, so it is not a zero-device RetailOS boot substitute |
| https://github.com/m-gsch/s5late | S5L8747 BootROM/DFU research and tooling | GPL-2.0 license present | Reuse only with GPL-2.0 compliance and clear separation/attribution |
| https://github.com/thgeraads/n7g | Nano 7G theme/resource research and tooling | License not confirmed in this audit | Research only; inspect each file before reuse |
| https://github.com/freemyipod/wInd3x | Device research and code-execution tooling | Check the specific repository and file headers before reuse | Research reference; no blind vendoring |

## Required input classes in Un1box

The importer and manifest must keep these classes distinct:
- `apple_update_ipsw`: complete official update archive; verify hash and model/build before extraction.
- `recovery_dfu_ipsw`: small recovery payload; only for recovery/DFU workflows.
- `bootrom_vrom`: ROM image, if lawfully supplied and correctly identified.
- `retail_os_image`: extracted OS image; not interchangeable with a live RAM snapshot.
- `resource_image`: UI/resource image extracted from firmware.
- `device_ram_capture`, `iram_capture`, `cpu_context_capture`: device-specific state; never represented as a clean firmware-only boot package.
- `disk_image`: user data/apps image; optional and separate from firmware.
- `unknown`: reject from boot until identified.

## Integration sequence

1. Implement official firmware download metadata and local hash verification. Download only on explicit user action; never commit the IPSW.
2. Implement IPSW archive inspection and safe extraction to app-private storage. Record file sizes and SHA-256 values in a local manifest.
3. Add distinct DFU/recovery and RetailOS admission checks. Recovery assets cannot mark the OS as bootable.
4. Validate user-owned NanoEmu capture files locally with `Portable/tools/validate_nano7_capture.py`; keep capture-resume distinct from firmware-only coldboot.
5. Port or independently implement the S5L8747 machine/peripheral model only after the NanoEmu license is clarified; otherwise implement against documented hardware behavior without copying code.
6. Add NanoGL/rendering and audio/storage integration after their APIs and licenses are reviewed.
7. Keep NanoOS and NanoApps as optional guest payloads, not substitutes for Apple's stock OS.
8. Add tests for wrong model, wrong build, truncated archive, hash mismatch, recovery-only input, missing OS, and mismatched capture metadata.

## Current limitations

- A local capture validator now emits a safe `launch_argv` array for the documented snap6 resume profile. It validates file presence and hashes only; it does not run QEMU or prove a boot. See [NANO7_CAPTURE_RESUME_BRIDGE.md](NANO7_CAPTURE_RESUME_BRIDGE.md). See [NANO7_CAPTURE_RESUME_BRIDGE.md](NANO7_CAPTURE_RESUME_BRIDGE.md).

- The official update archive is available, but an IPSW alone does not prove that Un1box can cold-boot RetailOS.
- The public NanoEmu README still requires a DumpRAM v6 device capture for its supported getting-started path; capture-free boot remains in progress. Public release assets are macOS DMGs, not the required private RAM snapshot.
- The upstream zero-device coldboot notes still list missing boot-chain inputs (including a recovered LLB, complete cold-start UEFI image and clean NAND/FTL startup). `--stub`/`--os-entry` are entry/preload modes, not proof of a full cold boot.
- Upstream boot research reports that a directly loadable RetailOS image cannot be obtained from the examined update IPSW without S5L8747 AES keys. The IPSW importer cannot turn that encrypted payload into a clean boot image; see [the coldboot blocker](NANO7_CAPTURE_RESUME_BRIDGE.md#zero-device-coldboot-blocker).
- Recovery/DFU is a separate boot path and is not equivalent to normal OS startup.
- No complete, redistributable set of Nano 7G RAM/IRAM/CPU-context captures has been verified for inclusion in Un1box.
- This catalog does not claim that DFU, Recovery, or RetailOS is currently implemented or working in Un1box.
