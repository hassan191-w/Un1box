#pragma once

#include <string>
#include <unordered_set>
#include <vector>

namespace nano7 {

enum class InputRole {
    Firmware,
    BlankVirtualDisk,
    CapturedRam,
    CapturedIram,
    CpuContext,
    CapturedDiskOverlay
};

struct BootInput {
    InputRole role;
    std::string path;
};

// Admission contract for the future firmware-only Nano 7G cold-boot path.
// This validates declarations only: it does not open files or boot a machine.
inline bool ValidateNoDeviceBootInputs(const std::vector<BootInput>& inputs,
                                       std::string* error) {
    bool has_firmware = false;
    unsigned blank_disk_count = 0;
    std::unordered_set<std::string> paths;
    for (const auto& input : inputs) {
        if (input.path.empty()) {
            if (error) *error = "boot input path is empty";
            return false;
        }
        if (!paths.insert(input.path).second) {
            if (error) *error = "duplicate boot input path";
            return false;
        }
        switch (input.role) {
            case InputRole::Firmware:
                has_firmware = true;
                break;
            case InputRole::BlankVirtualDisk:
                ++blank_disk_count;
                break;
            case InputRole::CapturedRam:
            case InputRole::CapturedIram:
            case InputRole::CpuContext:
            case InputRole::CapturedDiskOverlay:
                if (error) {
                    *error = "device-captured state is forbidden in no-device boot";
                }
                return false;
            default:
                if (error) *error = "unknown Nano 7G boot input role";
                return false;
        }
    }
    if (!has_firmware) {
        if (error) *error = "at least one user-supplied firmware input is required";
        return false;
    }
    if (blank_disk_count != 1) {
        if (error) *error = "exactly one newly generated blank virtual disk is required";
        return false;
    }
    if (error) error->clear();
    return true;
}

} // namespace nano7
