#pragma once

#include <cstdint>

namespace nano7 {

// Research-derived S5L8747/Nano 7G address windows. These constants are
// integration inputs, not a claim that the current Un1box backend boots them.
struct MemoryRegion {
    std::uint64_t base;
    std::uint64_t size;

    constexpr bool IsValid() const {
        return size != 0 &&
               base <= UINT64_MAX - size;
    }

    constexpr bool Contains(std::uint64_t address,
                            std::uint64_t length = 1) const {
        if (!IsValid() || length == 0 || address < base ||
            address > UINT64_MAX - length) {
            return false;
        }
        return address + length <= base + size;
    }

    constexpr bool Overlaps(const MemoryRegion& other) const {
        if (!IsValid() || !other.IsValid()) return false;
        return base < other.base + other.size &&
               other.base < base + size;
    }
};

inline constexpr MemoryRegion kDram{0x08000000ULL, 64ULL * 1024ULL * 1024ULL};
inline constexpr MemoryRegion kBootRomWindow{0x20000000ULL, 256ULL * 1024ULL};
inline constexpr MemoryRegion kSram{0x22000000ULL, 256ULL * 1024ULL};

constexpr bool IsValidMemoryMap() {
    return kDram.IsValid() && kBootRomWindow.IsValid() && kSram.IsValid() &&
           !kDram.Overlaps(kBootRomWindow) &&
           !kDram.Overlaps(kSram) &&
           !kBootRomWindow.Overlaps(kSram);
}

static_assert(IsValidMemoryMap(), "Nano 7G research memory windows overlap");

} // namespace nano7
