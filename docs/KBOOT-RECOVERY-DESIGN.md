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

The preparation recipe now produces a separate `kboot-recovery.bin` candidate for exactly the three targets below, using the matching IPSW RestoreRamDisk extracted to raw HFS+, plus the target's prepared kernelcache, DeviceTree, and synthetic identity. The candidate is included in the prepared output list and its SHA-256 is recorded in `device.lock.json`; the raw ramdisk's structural metadata and SHA-256 are recorded under `inputs.kboot_recovery_ramdisk`.

The native runtime still admits only the normal `kboot.bin` route for N18/N81. Recovery selection is deliberately disabled: candidate construction and file integrity checks do not prove that XNU can mount this restore userspace as `md0` or that its launch services complete under the guest machine. Do not enable Recovery mode or describe it as bootable until a matching guest boot succeeds for each target.


## Recovery asset admission contract

The current KBoot builder accepts a byte-for-byte raw HFS image as its RAM-disk input. A file merely named `recovery.dmg` is not sufficient evidence that it is suitable: IPSW restore ramdisks may be encrypted, compressed, wrapped in a disk-image container, or intended for Apple's restore/iBoot chain rather than direct XNU `md0` mounting.

A future preparation step must therefore:

1. Identify the exact Recovery component in the matching IPSW manifest for the target board and build; never borrow an image from another board or iOS build.
2. Decrypt and unpack it using the repository's supported IPSW/component pipeline. Do not treat a successful file read or non-zero file size as proof of compatibility.
3. Convert or extract it to a raw HFS image only through a format-aware implementation. Preserve the original source and record its digest alongside the derived image.
4. Validate the resulting filesystem as HFS/HFS+ and check that it contains a bootable Recovery userspace for that firmware (including the expected launch/init components and required device support). Reject unknown formats and incomplete images.
5. Build `kboot-recovery.bin` with that validated raw HFS image as `md0`, using the same board identity, kernelcache and DeviceTree from the matching prepared firmware.
6. Record source component identity, source digest, derived-image digest, KBoot digest, board, build, and validation version in the device lock. Admission must fail closed if any field is absent or any digest differs.

## Safe implementation order

- First implement and test the asset detector/validator independently. It must reject encrypted, compressed, non-HFS, truncated, and cross-build inputs with actionable errors.
- Then add a preparation output that is created only after validation succeeds. Keep the normal `kboot.bin` generation byte-for-byte unchanged.
- Only after real Recovery assets exist should native boot-mode admission be extended for N18/N81. At boot, require both the manifest records and the actual files, then select `kboot-recovery.bin`; never fall back to `kboot.bin` for a Recovery request.
- Keep the Android Recovery action unavailable until the native admission check can confirm the prepared assets. KBoot guest Recovery must not start the N72/K48 USB recovery bridge.

This contract deliberately prevents a normal system image, an unverified IPSW DMG, or an empty placeholder from being presented as a working Recovery environment. The current branch generates a measured candidate, but does not present it as bootable.


## Existing IPSW extraction pieces (audit update)

The repository already has part of the required component pipeline:

- `ipsw::build_components` resolves the board-specific `RestoreRamDisk` path from `BuildManifest.plist` (or legacy `Restore.plist`).
- `decrypt::decrypt` handles IMG3 payloads and AES-CBC decryption when the catalog provides the matching IV/key. It deliberately skips a keyed ramdisk when no key is available and logs a warning; a skipped file is not a usable Recovery asset.
- `udif::extract_rootfs` can extract a raw HFS/HFSX volume from a supported UDIF image, including Apple Partition Map / GPT layouts, or copy an already-raw HFS volume. Its UDIF reader currently supports raw, zero, zlib and ADC chunks; unsupported chunk codecs fail closed.
- `recovery_assets::validate_raw_hfs` then checks the extracted volume's HFS structure and digest.

The decrypt cache now writes ramdisk outputs by the IPSW member's basename rather than embedding the member's directory path. This matches the existing keybag consumer's basename lookup and avoids attempting to create nonexistent nested cache directories. The output-name helper has positive and negative unit tests.

This audit does **not** establish that any target's RestoreRamDisk is decryptable with the checked-in catalog keys, that every image uses a supported UDIF codec, or that the extracted Recovery userspace boots under KBoot. Those remain per-build checks before creating or advertising `kboot-recovery.bin`.

## Implemented validator (structural stage)

`crates/lighttouch-firmware/src/recovery_assets.rs` now exposes
`validate_raw_hfs(path)`. It rejects missing/short/non-HFS files, invalid allocation geometry,
truncated volume images, and invalid/empty HFS catalogs; successful validation returns the
format, image and volume sizes, block geometry, catalog counts, and SHA-256 for a future lock record.
Three negative unit tests cover non-HFS input, short input, and a truncated HFS volume.

This is deliberately only the structural stage. It does not decrypt an IPSW RestoreRamDisk,
prove the source component belongs to the selected board/build, inspect Recovery launch services,
or prove that the resulting userspace boots under KBoot. It is now called by the N18/N81
preparation recipe, which records a separate candidate artifact; runtime Recovery admission remains disabled.


## Extraction helper update

`recovery_assets::prepare_restore_ramdisk` now connects the existing IPSW component resolver, IMG3/AES decryptor, UDIF HFS extractor, and raw-HFS validator. It first verifies the IPSW board/build against the selected catalog entry, requires the RestoreRamDisk component to have actually been decrypted, extracts its HFS/HFSX volume, and returns the structural report with SHA-256. It fails closed when the component is absent, its key is unavailable, or the image/container is unsupported.

The ramdisk decrypt cache now uses the component basename, matching the existing keybag consumer. Positive and negative tests cover the basename helper. The extraction helper is now called from the normal preparation recipe for the three exact targets. It generates a target-specific raw HFS Recovery ramdisk and a separate `kboot-recovery.bin` candidate; these artifacts are measured and recorded in the preparation lock. They have not yet been guest-boot tested.


## Confirmed active scope

This KBoot Recovery workstream is limited to exactly these virtual devices/builds:

- iPod touch 3G (N18AP), iOS 5.1.1 / 9B206.
- iPod touch 4G (N81AP), iOS 6.1.3 / 10B329.
- iPod touch 4G (N81AP), iOS 6.1.6 / 10B500.

The iPad 1 and iPod touch 2G Recovery paths are considered already handled by their separate existing implementation and are not targets for this work. iOS 2.1.1, iPhone 4, iPhone 3GS, and all other devices are explicitly out of scope. The preparation helper now admits only the three exact N18/N81 catalog IDs above and rejects other firmware IDs. Historical compatibility records remain in `docs/COMPATIBILITY.md`; they are not part of this KBoot Recovery task.


## RestoreRamDisk catalog and extraction audit

The checked-in `Portable/firmware/firmware-catalog.json` contains exactly one entry for each active KBoot Recovery target:

| Entry | Product | Board | Build | RestoreRamDisk key material |
|---|---|---|---|---|
| `n18ap-9B206` | iPod3,1 / iOS 5.1.1 | `n18ap` | `9B206` | present; 16-byte IV and 32-byte AES key |
| `n81ap-10B329` | iPod4,1 / iOS 6.1.3 | `n81ap` | `10B329` | present; 16-byte IV and 32-byte AES key |
| `n81ap-10B500` | iPod4,1 / iOS 6.1.6 | `n81ap` | `10B500` | present; 16-byte IV and 32-byte AES key |

This confirms catalog metadata and key-field shape only. It does not prove that the corresponding IPSW downloads match their catalog hashes, that every encrypted component decrypts successfully, or that the resulting Recovery environment boots.

The current code path is: verify `Restore.plist` product/build/board → select the board's `RestoreRamDisk` component from `BuildManifest.plist` (or the legacy `Restore.plist` mapping) → decrypt the IMG3 DATA payload using the catalog IV/key → parse the resulting DMG as UDIF → expand supported raw/zero/zlib/ADC chunks → extract the HFS/HFSX partition → validate the raw HFS+ catalog. No additional LZSS stage is applied to the RestoreRamDisk component by this path; LZSS is used for the kernelcache. Unsupported UDIF chunk formats fail closed.

The preparation helper now preflights the exact component's IV/key lengths, avoids treating an old output file as the result of a failed extraction, and has a catalog regression test for all three target entries. Actual IPSW-based preparation and bootability remain unverified until the three firmware images are available and tested.

## First real IPSW extraction results (2026-12-08)

GitHub Actions run [47956902524](https://github.com/hassan191-w/Un1box/actions/runs/47956902524) completed successfully for all three exact target IPSWs. Each job downloaded the Apple-hosted IPSW, verified its pinned byte count, SHA-1 and SHA-256, built `firmwarekit`, decrypted the board/build-matched `RestoreRamDisk`, extracted the HFS+ volume, validated its catalog/root folder and SHA-256, uploaded a metadata-only JSON report, and removed the IPSW/decrypted working directory.

| Target | Raw HFS+ bytes | Allocation block | Blocks | Files | Folders | Raw HFS+ SHA-256 |
|---|---:|---:|---:|---:|---:|---|
| N18AP / 9B206 | 17,207,296 | 4,096 | 4,201 | 147 | 71 | `cbcfedc43604d27028a17c4f88337359345daafdbed8baa2fc62eac3e5a87f14` |
| N81AP / 10B329 | 9,953,280 | 4,096 | 2,430 | 167 | 72 | `a550dc6839c850d51d34381293ebf1723878d530eff4097b6a12a6865d91d2ac` |
| N81AP / 10B500 | 9,953,280 | 4,096 | 2,430 | 167 | 72 | `059f88ee1062ae4857020aecc677bfd384efe67ff58c0750c88dbb38af26b773` |

These values are the extracted raw HFS+ images, not the compressed IPSWs. The raw images were deliberately not published as artifacts; only compact reports were retained. The run proves successful decryption/extraction and structural HFS+ validation for these three exact builds. It does not prove that the Recovery userspace has all KBoot-required launch components or that XNU boots it as `md0`.

A follow-up CI pass now also emits a JSONL HFS path/metadata inventory for each image. This inventory is metadata-only and is intended to identify the Recovery launch/init files before attempting to create a `kboot-recovery.bin`. Normal `kboot.bin` generation remains unchanged. A separate `kboot-recovery.bin` candidate is now generated and recorded, but N18/N81 Recovery admission remains disabled until a guest boot test passes.

## Recovery userspace inventory results

The metadata-only inventories from Actions run [47957595426](https://github.com/hassan191-w/Un1box/actions/runs/47957595426) were inspected for all three builds. Each contains the same essential boot files with non-zero sizes and executable mode bits:

- `sbin/launchd` — the userspace init process.
- `private/etc/rc.boot` — the restore environment's early boot script.
- `usr/local/bin/restored_external` — the restore service executable.
- `usr/lib/dyld` — the dynamic linker.
- `System/Library/CoreServices/SystemVersion.plist`.
- The board-specific `usr/local/share/restore/options.n18.plist` or `options.n81.plist`.

The inventories contained 216 catalog entries for N18AP and 237 for each N81 build. A separate check over all three inventories found none of the required paths missing or empty, and all four executable files had executable mode bits. The workflow contains the same required-file check as a CI gate and includes its JSON result in the report artifact. The latest run [47960285846](https://github.com/hassan191-w/Un1box/actions/runs/47960285846) passed this gate for all three targets.

This is stronger evidence that the extracted image is a real Apple restore userspace, but it is still not a KBoot boot test. The candidate `kboot-recovery.bin` is now generated using the same prepared kernelcache, DeviceTree, and device identity as normal boot. Its trailer and embedded raw HFS payload are checked by CI. The remaining implementation stage is a guest boot test under each matching N18/N81 guest machine. Do not enable the Recovery UI or claim a successful boot until that test proves the restore environment reaches its expected userspace.

## Candidate KBoot image generation wired into preparation

The normal A4/S5L8920 preparation recipe now has a separate candidate-output path for exactly `n18ap-9B206`, `n81ap-10B329`, and `n81ap-10B500`:

- Normal `kboot.bin` is still built exactly as before.
- The recipe calls `prepare_restore_ramdisk` for the exact selected IPSW/catalog entry.
- It builds `kboot-recovery.bin` with the extracted raw HFS+ image as `md0`, reusing the same prepared kernelcache, DeviceTree, and device identity as normal boot.
- The candidate is included in the prepared output list and its SHA-256 is recorded in the device lock, together with the RestoreRamDisk structural report.
- No Recovery boot-mode selection or UI availability was enabled. N18/N81 Recovery remains fail-closed until a full preparation run produces the candidate and a guest boot test confirms the expected userspace starts.

The change compiled successfully and the complete `lighttouch-firmware` test job passed in Actions run [47958136087](https://github.com/hassan191-w/Un1box/actions/runs/47958136087). This is a compile/unit-test result only. Subsequent full IPSW preparation runs [47960177953](https://github.com/hassan191-w/Un1box/actions/runs/47960177953) and [47960285846](https://github.com/hassan191-w/Un1box/actions/runs/47960285846) generated and checked the three separate candidate images. No successful guest boot is claimed.


## Candidate KBoot CI results (2026-12-08)

Actions run [47959338820](https://github.com/hassan191-w/Un1box/actions/runs/47959338820) completed successfully for all three targets after correcting the workflow's candidate-builder argument invocation. Each job passed IPSW checksum verification, firmwarekit build, RestoreRamDisk decryption/HFS extraction, userspace-file gate, KBoot candidate generation, metadata-report upload, and workspace cleanup.

| Target | Raw HFS+ bytes | Raw HFS+ SHA-256 | Candidate bytes | Candidate SHA-256 | Userspace gate |
|---|---:|---|---:|---|---|
| N18AP / 9B206 | 17,207,296 | `cbcfedc43604d27028a17c4f88337359345daafdbed8baa2fc62eac3e5a87f14` | 27,067,456 | `bdbae7c6dc790b4e7ad21f6a0cde716cef3fd345c4b536e5059c8f70bcad0100` | passed |
| N81AP / 10B329 | 9,953,280 | `a550dc6839c850d51d34381293ebf1723878d530eff4097b6a12a6865d91d2ac` | 23,767,104 | `f832b94bb4a09889fe5d6f465b32894d771ebd54ff73adf6faae3dd23ed61b15` | passed |
| N81AP / 10B500 | 9,953,280 | `059f88ee1062ae4857020aecc677bfd384efe67ff58c0750c88dbb38af26b773` | 23,763,008 | `3c5867d2fa4a40de87a570f0b8d3e801ced3747af5f2b836c9a810dc00a4ceae` | passed |

The earlier table above had the three extracted-image results assigned to the wrong target rows; the corrected mapping here is confirmed by both the run's target-specific JSON reports and its job logs. Candidate reports are marked `candidate-built-not-boot-tested`. The candidate binaries and Apple firmware payloads were not uploaded; only metadata reports were retained. This is a successful build/structural gate, not a guest boot test. N18/N81 Recovery UI and boot-mode admission remain disabled until the guest reaches the expected restore userspace under KBoot.


## Candidate container self-check and guest-test gate (2026-12-08)

The ephemeral candidate builder now performs additional format-level checks immediately after writing `kboot-recovery.bin`:

- The file must end with the KBoot `K48KBOOT` trailer.
- The trailer's declared image-payload length must be non-zero and remain before the trailer.
- The exact extracted raw HFS+ ramdisk bytes must occur inside the declared KBoot image payload.
- The report records `kboot_trailer: valid`, `ramdisk_embedded: true`, and the declared payload length.

This guards against an empty/truncated candidate or a candidate that accidentally omitted the intended ramdisk. It remains a container-integrity check, not evidence that XNU accepts the memory map, mounts `md0`, or reaches restore `launchd`. The new verifier is being compiled/tested in Actions run [47960165451](https://github.com/hassan191-w/Un1box/actions/runs/47960165451); the candidate workflow must also be rerun against this verifier before its reports can be treated as the new gate.

### Guest test requirements

The repository's Linux runtime documents a QEMU KBoot route for N81 that consumes `kboot.bin` plus matching prepared base/assets. The firmware-only CI job currently does not build or launch that QEMU guest; it cleans the IPSW and candidate payload after producing metadata. A valid guest test therefore needs a separate isolated runtime lane with:

1. The exact target's fully prepared base and matching ARMv7 guest package.
2. The exact `kboot-recovery.bin` injected as the KBoot boot input without changing the normal boot image.
3. A fresh writable state and isolated QEMU worker.
4. Captured serial/guest diagnostics and a bounded startup deadline.
5. Positive evidence that the restore userspace reaches `launchd` and its expected restore services, not merely QEMU process startup or a visible boot logo.
6. Clean guest shutdown and state/lease cleanup.

The current Linux runtime documentation explicitly describes the n81 prepared KBoot route; it does not yet provide a retained N18 Recovery guest-boot acceptance run. Do not infer N18 guest support from the firmware builder's N18 DeviceTree support alone. Until a matching QEMU machine route and the guest evidence above exist for each target, all three Recovery modes remain unavailable and the PR remains draft.
