#pragma once

#include <string>

namespace lt {

/* A Recovery request starts SecureROM in DFU, then the Android worker uploads
 * the firmware-matched iBSS and verifies the Recovery re-enumeration. */
inline bool boot_mode_requires_ibss(const std::string &mode)
{
    return mode == "recovery";
}

} // namespace lt
