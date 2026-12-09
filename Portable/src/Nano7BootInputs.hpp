#pragma once

#include <string>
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
// This deliberately does not open files or claim that a machine can boot.
inline bool ValidateNoDeviceBootInputs(const std::vector<BootInput>& inputs,
                                       std::string* error) {
    bool has_firmware = false;
    bool has_blank_disk = false;
    for (const auto& input : inputs) {
        switch (input.role) {
            case InputRole::Firmware:
                has_firmware = true;
                break;
            case InputRole::BlankVirtualDisk:
                has_blank_disk = true;
                break;
            case InputRole::CapturedRam:
            case InputRole::CapturedIram:
            case InputRole::CpuContext:
            case InputRole::CapturedDiskOverlay:
                if (error) {
                    *error = "device-captured state is forbidden in no-device boot";
                }
                return false;
        }
        if (input.path.empty()) {
            if (error) *error = "boot input path is empty";
            return false;
        }
    }
    if (!has_firmware) {
        if (error) *error = "at least one user-supplied firmware input is required";
        return false;
    }
    if (!has_blank_disk) {
        if (error) *error = "a newly generated blank virtual disk is required";
        return false;
    }
    if (error) {
        error->clear();
    }
    return true;
}

} // namespace nano7
