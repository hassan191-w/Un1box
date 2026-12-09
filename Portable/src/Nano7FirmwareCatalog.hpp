#pragma once

#include <cstdint>
#include <string>

namespace nano7 {

enum class FirmwareKind {
    AppleUpdateIpsw,
    RecoveryDfuIpsw,
    RetailOsImage,
    BootRom,
    ResourceImage,
    DeviceCapture,
    Unknown
};

enum class NanoRevision { Initial2012, RevisionA2015, Unknown };

struct FirmwareRecord {
    FirmwareKind kind;
    NanoRevision revision;
    const char* build;
    uint64_t expected_size;
    const char* expected_sha256; // Empty means no verified digest is published here.
};

// Values are intentionally limited to entries with a source recorded in
// docs/NANO7_COMPONENT_CATALOG.md. Recovery payloads are never RetailOS.
inline constexpr FirmwareRecord kNano7FirmwareRecords[] = {
    {FirmwareKind::AppleUpdateIpsw, NanoRevision::RevisionA2015, "39A10023",
     121168449ull, "960d570aa073f278f21b2c99d1aa3601ef136539353492b71cc71f462870a252"},
    {FirmwareKind::RecoveryDfuIpsw, NanoRevision::Initial2012, "37A40005",
     689191ull, ""},
    {FirmwareKind::RecoveryDfuIpsw, NanoRevision::RevisionA2015, "39A10023",
     689195ull, ""}
};

struct FirmwareMetadata {
    FirmwareKind kind = FirmwareKind::Unknown;
    NanoRevision revision = NanoRevision::Unknown;
    std::string build;
    uint64_t size = 0;
    std::string sha256;
};

enum class FirmwareCheck {
    Accepted,
    UnknownKind,
    WrongSize,
    WrongDigest,
    WrongRevision,
    WrongBuild,
    RecoveryIsNotRetailOs,
    CapturedStateIsNotFirmware
};

// Validate a recovery/DFU payload for the recovery path only. Acceptance here
// must never be interpreted as a RetailOS boot admission.
inline FirmwareCheck CheckRecoveryMetadata(const FirmwareMetadata& input) {
    if (input.kind != FirmwareKind::RecoveryDfuIpsw)
        return FirmwareCheck::UnknownKind;
    for (const auto& record : kNano7FirmwareRecords) {
        if (record.kind != FirmwareKind::RecoveryDfuIpsw)
            continue;
        if (record.revision != input.revision)
            continue;
        if (record.build != input.build)
            continue;
        if (record.expected_size != input.size)
            return FirmwareCheck::WrongSize;
        return FirmwareCheck::Accepted;
    }
    bool revision_exists = false;
    for (const auto& record : kNano7FirmwareRecords)
        revision_exists = revision_exists ||
            (record.kind == FirmwareKind::RecoveryDfuIpsw && record.revision == input.revision);
    return revision_exists ? FirmwareCheck::WrongBuild : FirmwareCheck::WrongRevision;
}

// This is a metadata admission check only. The caller must independently
// hash the actual file and inspect the IPSW archive before marking it usable.
inline FirmwareCheck CheckFirmwareMetadata(const FirmwareMetadata& input) {
    if (input.kind == FirmwareKind::Unknown)
        return FirmwareCheck::UnknownKind;
    if (input.kind == FirmwareKind::DeviceCapture)
        return FirmwareCheck::CapturedStateIsNotFirmware;
    if (input.kind == FirmwareKind::RecoveryDfuIpsw)
        return FirmwareCheck::RecoveryIsNotRetailOs;

    bool known_kind = false;
    for (const auto& record : kNano7FirmwareRecords) {
        if (record.kind != input.kind)
            continue;
        known_kind = true;
        if (record.revision != input.revision)
            continue;
        if (record.build != input.build)
            continue;
        if (record.expected_size != input.size)
            return FirmwareCheck::WrongSize;
        if (record.expected_sha256[0] != '\0' &&
            record.expected_sha256 != input.sha256)
            return FirmwareCheck::WrongDigest;
        return FirmwareCheck::Accepted;
    }
    if (!known_kind)
        return FirmwareCheck::UnknownKind;
    bool revision_exists = false;
    for (const auto& record : kNano7FirmwareRecords)
        revision_exists = revision_exists || (record.kind == input.kind && record.revision == input.revision);
    if (!revision_exists)
        return FirmwareCheck::WrongRevision;
    return FirmwareCheck::WrongBuild;
}

} // namespace nano7
