#pragma once

#include <algorithm>
#include <cstddef>
#include <string>

namespace lt {

inline bool boot_mode_supported(const std::string &board, const std::string &strategy, const std::string &mode)
{
    if (mode == "normal")
        return true;
    if (board == "n72ap")
        return mode == "recovery" || mode == "dfu";
    return board == "k48ap" && strategy == "iboot" && mode == "recovery";
}

inline bool boot_mode_requires_ibss(const std::string &mode)
{
    return mode == "recovery";
}

/* The upstream N72 ROM-DFU setup blanks only the LLB/iBoot image region. */
inline bool prepare_n72_secure_rom_nor(std::string &nor)
{
    constexpr std::size_t image_begin = 0x8000;
    constexpr std::size_t image_end = 0xfc000;
    if (nor.size() < image_end)
        return false;
    std::fill(nor.begin() + image_begin, nor.begin() + image_end, static_cast<char>(0xff));
    return true;
}

} // namespace lt
