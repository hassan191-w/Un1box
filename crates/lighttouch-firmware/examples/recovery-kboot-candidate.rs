//! Build an ephemeral KBoot Recovery candidate from a previously verified raw RestoreRamDisk.
//! The candidate is measured and discarded by CI; Apple firmware payloads are never uploaded.
use lighttouch_firmware::{entry::Entry, identity::UnitIdentity, kboot};
use std::{env, path::PathBuf};

fn required(args: &[String], name: &str) -> Result<String, String> {
    args.iter().position(|a| a == name).and_then(|i| args.get(i + 1)).cloned()
        .ok_or_else(|| format!("{name} is required"))
}

fn run() -> Result<(), String> {
    let args: Vec<String> = env::args().skip(1).collect();
    let catalog = PathBuf::from(required(&args, "--catalog")?);
    let id = required(&args, "--id")?;
    let decrypted = PathBuf::from(required(&args, "--decrypted-dir")?);
    let ramdisk = PathBuf::from(required(&args, "--ramdisk")?);
    let out = PathBuf::from(required(&args, "--out")?);

    let (model, expected_board, expected_product, expected_version, expected_build) = match id.as_str() {
        "n18ap-9B206" => ("MC008", "n18ap", "iPod3,1", "5.1.1", "9B206"),
        "n81ap-10B329" => ("MC540", "n81ap", "iPod4,1", "6.1.3", "10B329"),
        "n81ap-10B500" => ("MC540", "n81ap", "iPod4,1", "6.1.6", "10B500"),
        _ => return Err(format!("{id}: target is outside the approved Recovery scope")),
    };
    let entry = Entry::load_from_catalog(&catalog, &id).map_err(|e| e.to_string())?;
    if (entry.board.as_str(), entry.product_type.as_str(), entry.version.as_str(), entry.build.as_str())
        != (expected_board, expected_product, expected_version, expected_build) {
        return Err(format!("{id}: catalog identity does not match the approved board/build"));
    }
    if !ramdisk.is_file() || !decrypted.join("kernelcache.mach").is_file()
        || !decrypted.join("DeviceTree.bin").is_file() {
        return Err("candidate inputs are incomplete (raw ramdisk, kernelcache, or DeviceTree missing)".into());
    }

    let seed = format!("{id}-default");
    let identity = UnitIdentity::synthesize(&seed, "16g", Some(model)).map_err(|e| e.to_string())?;
    if let Some(parent) = out.parent() { std::fs::create_dir_all(parent).map_err(|e| e.to_string())?; }
    let _ = std::fs::remove_file(&out);
    kboot::write(&decrypted, &out, &identity, kboot::DEFAULT_BOOT_ARGS, Some(&ramdisk), None)
        .map_err(|e| e.to_string())?;

    // Validate the KBoot container trailer and confirm that the exact raw HFS ramdisk
    // is embedded in the declared image payload. This is a format check, not a guest boot test.
    let candidate = std::fs::read(&out).map_err(|e| e.to_string())?;
    if candidate.len() < 24 || &candidate[candidate.len() - 24..candidate.len() - 16] != b"K48KBOOT" {
        return Err("KBoot candidate has no valid K48KBOOT trailer".into());
    }
    let trailer = &candidate[candidate.len() - 16..];
    let image_bytes = u32::from_le_bytes(trailer[12..16].try_into().map_err(|_| "invalid KBoot trailer")?) as usize;
    if image_bytes == 0 || image_bytes > candidate.len() - 24 {
        return Err("KBoot trailer declares an invalid image length".into());
    }
    let ramdisk_bytes = std::fs::read(&ramdisk).map_err(|e| e.to_string())?;
    if !candidate[..image_bytes].windows(ramdisk_bytes.len()).any(|window| window == ramdisk_bytes) {
        return Err("the exact raw HFS ramdisk is not embedded in the KBoot image payload".into());
    }
    let bytes = candidate.len() as u64;
    let sha256 = lighttouch_firmware::cache::sha256_file(&out).map_err(|e| e.to_string())?;
    println!("{}", serde_json::json!({
        "target": id, "board": expected_board, "build": expected_build,
        "candidate": "kboot-recovery.bin", "bytes": bytes, "sha256": sha256,
        "ramdisk_sha256": lighttouch_firmware::cache::sha256_file(&ramdisk).map_err(|e| e.to_string())?,
        "kboot_trailer": "valid",
        "ramdisk_embedded": true,
        "image_payload_bytes": image_bytes,
        "boot_args": kboot::DEFAULT_BOOT_ARGS,
        "result": "candidate-built-not-boot-tested"
    }));
    Ok(())
}

fn main() {
    if let Err(error) = run() {
        eprintln!("recovery-kboot-candidate: {error}");
        std::process::exit(1);
    }
}
