#include "../src/Nano7BootInputs.hpp"

#include <cassert>
#include <string>
#include <vector>

using nano7::BootInput;
using nano7::InputRole;

int main() {
    std::string error;
    const std::vector<BootInput> clean{
        {InputRole::Firmware, "/user/firmware/bootrom.bin"},
        {InputRole::Firmware, "/user/firmware/retailos.img"},
        {InputRole::BlankVirtualDisk, "/app/state/nano7-empty.img"}
    };
    assert(nano7::ValidateNoDeviceBootInputs(clean, &error));
    assert(error.empty());

    const std::vector<BootInput> missing_firmware{
        {InputRole::BlankVirtualDisk, "/app/state/empty.img"}
    };
    assert(!nano7::ValidateNoDeviceBootInputs(missing_firmware, &error));
    assert(error == "at least one user-supplied firmware input is required");

    const std::vector<BootInput> missing_disk{
        {InputRole::Firmware, "/user/firmware/retailos.img"}
    };
    assert(!nano7::ValidateNoDeviceBootInputs(missing_disk, &error));
    assert(error == "exactly one newly generated blank virtual disk is required");

    const std::vector<BootInput> multiple_disks{
        {InputRole::Firmware, "/user/firmware/retailos.img"},
        {InputRole::BlankVirtualDisk, "/app/state/disk-a.img"},
        {InputRole::BlankVirtualDisk, "/app/state/disk-b.img"}
    };
    assert(!nano7::ValidateNoDeviceBootInputs(multiple_disks, &error));
    assert(error == "exactly one newly generated blank virtual disk is required");

    const InputRole forbidden[] = {
        InputRole::CapturedRam, InputRole::CapturedIram,
        InputRole::CpuContext, InputRole::CapturedDiskOverlay
    };
    for (const auto role : forbidden) {
        const std::vector<BootInput> contaminated{
            {InputRole::Firmware, "/user/firmware/retailos.img"},
            {InputRole::BlankVirtualDisk, "/app/state/empty.img"},
            {role, "/captures/device-state.bin"}
        };
        assert(!nano7::ValidateNoDeviceBootInputs(contaminated, &error));
        assert(error == "device-captured state is forbidden in no-device boot");
    }

    const std::vector<BootInput> empty_path{
        {InputRole::Firmware, ""},
        {InputRole::BlankVirtualDisk, "/app/state/empty.img"}
    };
    assert(!nano7::ValidateNoDeviceBootInputs(empty_path, &error));
    assert(error == "boot input path is empty");

    const std::vector<BootInput> duplicate_path{
        {InputRole::Firmware, "/user/firmware/shared.bin"},
        {InputRole::BlankVirtualDisk, "/user/firmware/shared.bin"}
    };
    assert(!nano7::ValidateNoDeviceBootInputs(duplicate_path, &error));
    assert(error == "duplicate boot input path");

    const std::vector<BootInput> unknown_role{
        {InputRole::Firmware, "/user/firmware/retailos.img"},
        {InputRole::BlankVirtualDisk, "/app/state/empty.img"},
        {static_cast<InputRole>(999), "/unexpected/input.bin"}
    };
    assert(!nano7::ValidateNoDeviceBootInputs(unknown_role, &error));
    assert(error == "unknown Nano 7G boot input role");
    return 0;
}
