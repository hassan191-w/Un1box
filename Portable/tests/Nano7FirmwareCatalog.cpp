#include "../src/Nano7FirmwareCatalog.hpp"

#include <cassert>
#include <string>

using namespace nano7;

int main() {
    const FirmwareMetadata official{
        FirmwareKind::AppleUpdateIpsw, NanoRevision::RevisionA2015,
        "39A10023", 121168449ull,
        "960d570aa073f278f21b2c99d1aa3601ef136539353492b71cc71f462870a252"
    };
    assert(CheckFirmwareMetadata(official) == FirmwareCheck::Accepted);

    auto wrong_hash = official;
    wrong_hash.sha256 = std::string(64, '0');
    assert(CheckFirmwareMetadata(wrong_hash) == FirmwareCheck::WrongDigest);

    auto wrong_size = official;
    --wrong_size.size;
    assert(CheckFirmwareMetadata(wrong_size) == FirmwareCheck::WrongSize);

    auto wrong_build = official;
    wrong_build.build = "39A00025";
    assert(CheckFirmwareMetadata(wrong_build) == FirmwareCheck::WrongBuild);

    auto wrong_revision = official;
    wrong_revision.revision = NanoRevision::Initial2012;
    assert(CheckFirmwareMetadata(wrong_revision) == FirmwareCheck::WrongRevision);

    const FirmwareMetadata initial_recovery{
        FirmwareKind::RecoveryDfuIpsw, NanoRevision::Initial2012,
        "37A40005", 689191ull, ""
    };
    assert(CheckFirmwareMetadata(initial_recovery) == FirmwareCheck::RecoveryIsNotRetailOs);
    assert(CheckRecoveryMetadata(initial_recovery) == FirmwareCheck::Accepted);
    auto damaged_recovery = initial_recovery;
    ++damaged_recovery.size;
    assert(CheckRecoveryMetadata(damaged_recovery) == FirmwareCheck::WrongSize);

    const FirmwareMetadata revision_a_recovery{
        FirmwareKind::RecoveryDfuIpsw, NanoRevision::RevisionA2015,
        "39A10023", 689195ull, ""
    };
    assert(CheckFirmwareMetadata(revision_a_recovery) == FirmwareCheck::RecoveryIsNotRetailOs);
    assert(CheckRecoveryMetadata(revision_a_recovery) == FirmwareCheck::Accepted);

    auto captured = official;
    captured.kind = FirmwareKind::DeviceCapture;
    assert(CheckFirmwareMetadata(captured) == FirmwareCheck::CapturedStateIsNotFirmware);

    auto unknown = official;
    unknown.kind = FirmwareKind::Unknown;
    assert(CheckFirmwareMetadata(unknown) == FirmwareCheck::UnknownKind);
    return 0;
}
