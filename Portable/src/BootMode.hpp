#pragma once

#include <string>

namespace lt {

/* DFU is a real SecureROM entry state. Recovery is not: it requires a
 * firmware-matched iBSS upload after DFU enumeration. Keep the mode rejected
 * until the worker owns and verifies that upload path. */
inline bool boot_mode_can_start_without_ibss(const std::string &mode)
{
    return mode == "normal" || mode == "dfu";
}

inline const char *boot_mode_unavailable_reason(const std::string &mode)
{
    return mode == "recovery"
        ? "Recovery requires uploading the firmware-matched iBSS from the selected IPSW; the Android uploader is not implemented"
        : nullptr;
}

} // namespace lt
