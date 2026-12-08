//! Fail-closed validation for a candidate KBoot guest Recovery RAM disk.
//!
//! This validates the *container and HFS+ catalog structure*, not that Apple's Recovery userspace
//! can boot on the target board. Callers must separately prove IPSW component identity/build match
//! and must never advertise KBoot Recovery based on this structural check alone.
use crate::{files, hfs::Volume, Result};
use std::path::Path;

/// Facts recorded by a preparation manifest after structural validation.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct RawHfsReport {
    pub format: String,
    pub bytes: u64,
    pub volume_bytes: u64,
    pub block_size: u64,
    pub total_blocks: u64,
    pub file_count: u64,
    pub folder_count: u64,
    pub sha256: String,
}

/// Only the two requested KBoot Recovery targets are admitted here. iPad 1 and iPod touch 2G
/// use their already-established paths and are intentionally outside this preparation helper.
fn is_supported_kboot_recovery_target(entry: &crate::entry::Entry) -> bool {
    let expected = match entry.id.as_str() {
        "n18ap-9B206" => ("n18ap", "iPod3,1", "5.1.1", "9B206"),
        "n81ap-10B329" => ("n81ap", "iPod4,1", "6.1.3", "10B329"),
        "n81ap-10B500" => ("n81ap", "iPod4,1", "6.1.6", "10B500"),
        _ => return false,
    };
    (entry.board.as_str(), entry.product_type.as_str(), entry.version.as_str(), entry.build.as_str()) == expected
}

/// Decrypt the matching IPSW RestoreRamDisk, extract its HFS/HFSX volume from the supported
/// raw/UDIF container formats, and validate the resulting image before it can be used as md0.
/// This deliberately fails if the catalog has no usable key or if the component is not present.
pub fn prepare_restore_ramdisk(
    ipsw: &crate::ipsw::Ipsw,
    entry: &crate::entry::Entry,
    decrypted_dir: &Path,
    raw_hfs_out: &Path,
    log: &dyn Fn(&str),
) -> Result<RawHfsReport> {
    if !is_supported_kboot_recovery_target(entry) {
        return Err(crate::unsupported!(
            "{}: KBoot Recovery preparation is limited to iPod touch 3G 5.1.1 and iPod touch 4G 6.1.3/6.1.6", entry.id
        ));
    }
    let restore = crate::ipsw::RestoreInfo::read(ipsw)?;
    restore.verify(entry)?;
    let components = crate::ipsw::build_components(ipsw, &entry.board)?;
    let member = components.get("RestoreRamDisk")
        .ok_or_else(|| crate::unsupported!("{}: IPSW has no RestoreRamDisk component", entry.id))?;
    let decrypted_name = crate::decrypt::ramdisk_output_name(member)?;

    // Fail before touching the decrypt cache when the catalog entry does not contain a complete
    // AES key pair for this exact RestoreRamDisk member.
    let ramdisk_key = entry.key_for_path(member)?;
    let iv = ramdisk_key.iv.as_deref().and_then(crate::entry::from_hex);
    let key = crate::entry::from_hex(&ramdisk_key.key);
    if iv.as_ref().map(Vec::len) != Some(16) || key.as_ref().map(Vec::len) != Some(32) {
        return Err(crate::unsupported!(
            "{}: RestoreRamDisk catalog entry must have a 16-byte IV and 32-byte AES key",
            entry.id
        ));
    }

    let decrypted = crate::decrypt::decrypt(ipsw, entry, decrypted_dir, false, log)?;
    if !decrypted.files.iter().any(|name| name == &decrypted_name) {
        return Err(crate::unsupported!(
            "{}: RestoreRamDisk was not decrypted (matching key may be unavailable)", entry.id
        ));
    }
    let decrypted_path = decrypted_dir.join(decrypted_name);
    if let Some(parent) = raw_hfs_out.parent().filter(|p| !p.as_os_str().is_empty()) {
        std::fs::create_dir_all(parent)?;
    }
    // Never let a previous successful image survive a failed extraction and be mistaken for
    // the current IPSW's Recovery RAM disk.
    match std::fs::remove_file(raw_hfs_out) {
        Ok(()) => {}
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
        Err(e) => return Err(e.into()),
    }
    crate::udif::extract_rootfs(&decrypted_path, raw_hfs_out)?;
    validate_raw_hfs(raw_hfs_out)
}

/// Validate a *raw* HFS+/HFSX volume suitable for passing to the KBoot builder as md0.
///
/// DMG/UDIF, partition maps, encrypted payloads, compressed streams, and truncated images are
/// rejected. Conversion/extraction must happen before this function is called.
pub fn validate_raw_hfs(path: &Path) -> Result<RawHfsReport> {
    let metadata = std::fs::metadata(path)
        .map_err(|e| crate::unsupported!("Recovery image {} is unavailable: {e}", path.display()))?;
    let bytes = metadata.len();
    if bytes < 1536 {
        return Err(crate::unsupported!("Recovery image is too small to contain an HFS+ volume header"));
    }

    let volume = Volume::open(path, false)?;
    if volume.block_size < 512 || !volume.block_size.is_power_of_two() {
        return Err(crate::unsupported!("Recovery HFS image has an invalid allocation block size"));
    }
    if volume.total_blocks == 0 {
        return Err(crate::unsupported!("Recovery HFS image declares zero allocation blocks"));
    }
    let volume_bytes = volume.block_size.checked_mul(volume.total_blocks)
        .ok_or_else(|| crate::unsupported!("Recovery HFS image geometry overflows"))?;
    if volume_bytes > bytes {
        return Err(crate::unsupported!(
            "Recovery HFS image is truncated: volume needs {volume_bytes} bytes, file has {bytes}"
        ));
    }

    let catalog = volume.catalog()
        .map_err(|e| crate::unsupported!("Recovery HFS catalog is invalid: {}", e.message))?;
    if !catalog.iter().any(|record| record.cnid == 2 && record.kind == crate::hfs::volume::Kind::Folder) {
        return Err(crate::unsupported!("Recovery HFS catalog has no root folder"));
    }
    if catalog.is_empty() {
        return Err(crate::unsupported!("Recovery HFS catalog is empty"));
    }

    Ok(RawHfsReport {
        format: volume.signature.clone(),
        bytes,
        volume_bytes,
        block_size: volume.block_size,
        total_blocks: volume.total_blocks,
        file_count: volume.file_count,
        folder_count: volume.folder_count,
        sha256: files::sha256_file(path)?,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_a_non_hfs_file() {
        let path = std::env::temp_dir().join(format!("lt-recovery-not-hfs-{}.img", std::process::id()));
        std::fs::write(&path, vec![0u8; 4096]).unwrap();
        assert!(validate_raw_hfs(&path).is_err());
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn rejects_a_short_file() {
        let path = std::env::temp_dir().join(format!("lt-recovery-short-{}.img", std::process::id()));
        std::fs::write(&path, b"H+").unwrap();
        assert!(validate_raw_hfs(&path).is_err());
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn rejects_a_truncated_hfs_header() {
        let path = std::env::temp_dir().join(format!("lt-recovery-truncated-{}.img", std::process::id()));
        let mut image = vec![0u8; 4096];
        image[1024..1026].copy_from_slice(b"H+");
        image[1024 + 40..1024 + 44].copy_from_slice(&4096u32.to_be_bytes());
        image[1024 + 44..1024 + 48].copy_from_slice(&8u32.to_be_bytes());
        std::fs::write(&path, image).unwrap();
        assert!(validate_raw_hfs(&path).is_err());
        let _ = std::fs::remove_file(path);
    }
}

#[cfg(test)]
mod target_tests {
    use super::is_supported_kboot_recovery_target;
    use crate::entry::Entry;

    fn entry(id: &str) -> Entry {
        let (board, product_type, version, build) = match id {
            "n18ap-9B206" => ("n18ap", "iPod3,1", "5.1.1", "9B206"),
            "n81ap-10B329" => ("n81ap", "iPod4,1", "6.1.3", "10B329"),
            "n81ap-10B500" => ("n81ap", "iPod4,1", "6.1.6", "10B500"),
            _ => ("", "", "", ""),
        };
        Entry {
            id: id.into(), board: board.into(), product_type: product_type.into(),
            version: version.into(), build: build.into(), released: None,
            prerelease: None, prerelease_number: None, status: String::new(),
            status_note: None, media: None,
            source: crate::entry::Source { kind: String::new(), url: None, sha1: None,
                bytes: None, resource: None, mirrors: None, member: None,
                archive_sha1: None, archive_bytes: None },
            keys: Default::default(), recipe: None,
            emulator: crate::entry::Emulator { min_protocol: 0 },
            estimates: crate::entry::Estimates { prepared_bytes: 0, peak_bytes: 0, seconds: 0 },
        }
    }

    #[test]
    fn admits_only_the_requested_touch_3g_and_4g_builds() {
        for id in ["n18ap-9B206", "n81ap-10B329", "n81ap-10B500"] {
            assert!(is_supported_kboot_recovery_target(&entry(id)), "{id}");
        }
        for id in ["n72ap-7E18", "n72ap-8C148", "n90ap-8C148", "n88ap-9B206", "n18ap-8C148"] {
            assert!(!is_supported_kboot_recovery_target(&entry(id)), "{id}");
        }
    }

    #[test]
    fn rejects_target_ids_with_mismatched_board_or_build_metadata() {
        let mut e = entry("n18ap-9B206");
        e.board = "n81ap".into();
        e.product_type = "iPod4,1".into();
        e.version = "6.1.3".into();
        e.build = "10B329".into();
        assert!(!is_supported_kboot_recovery_target(&e));
    }

    #[test]
    fn requested_catalog_entries_have_exact_restore_ramdisk_keys() {
        let catalog: serde_json::Value = serde_json::from_str(include_str!("../../../Portable/firmware/firmware-catalog.json")).unwrap();
        let entries = catalog["entries"].as_array().unwrap();
        let expected = [
            ("n18ap-9B206", "n18ap", "iPod3,1", "5.1.1", "9B206"),
            ("n81ap-10B329", "n81ap", "iPod4,1", "6.1.3", "10B329"),
            ("n81ap-10B500", "n81ap", "iPod4,1", "6.1.6", "10B500"),
        ];
        for (id, board, product, version, build) in expected {
            let matches: Vec<_> = entries.iter().filter(|e| e["id"] == id).collect();
            assert_eq!(matches.len(), 1, "catalog must contain exactly one {id}");
            let e = matches[0];
            assert_eq!(e["board"], board, "{id} board");
            assert_eq!(e["product_type"], product, "{id} product");
            assert_eq!(e["version"], version, "{id} version");
            assert_eq!(e["build"], build, "{id} build");
            let ramdisk = &e["keys"]["RestoreRamDisk"];
            assert!(ramdisk["file"].as_str().unwrap().ends_with(".dmg"), "{id} ramdisk filename");
            let iv = ramdisk["iv"].as_str().unwrap();
            let key = ramdisk["key"].as_str().unwrap();
            assert_eq!(iv.len(), 32, "{id} IV must be 16-byte hex");
            assert_eq!(key.len(), 64, "{id} AES key must be 32-byte hex");
            assert!(iv.bytes().all(|b| b.is_ascii_hexdigit()), "{id} IV hex");
            assert!(key.bytes().all(|b| b.is_ascii_hexdigit()), "{id} key hex");

            // Exercise the same basename lookup used by prepare_restore_ramdisk, not just
            // the JSON shape. A catalog key with a plausible name but a mismatched filename
            // must not pass this regression test.
            let parsed: Entry = serde_json::from_value(e.clone()).unwrap();
            let member = format!("Firmware/dfu/{}", ramdisk["file"].as_str().unwrap());
            let resolved = parsed.key_for_path(&member).unwrap();
            assert_eq!(resolved.file, ramdisk["file"].as_str().unwrap(), "{id} key path");
            assert_eq!(resolved.iv.as_deref(), Some(iv), "{id} IV resolution");
            assert_eq!(resolved.key, key, "{id} AES key resolution");
        }
    }
}
