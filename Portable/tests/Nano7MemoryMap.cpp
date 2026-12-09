#include "../src/Nano7MemoryMap.hpp"

#include <cassert>
#include <cstdint>

int main() {
    using nano7::MemoryRegion;

    static_assert(nano7::kDram.base == 0x08000000ULL);
    static_assert(nano7::kDram.size == 64ULL * 1024ULL * 1024ULL);
    static_assert(nano7::kBootRomWindow.base == 0x20000000ULL);
    static_assert(nano7::kBootRomWindow.size == 256ULL * 1024ULL);
    static_assert(nano7::kSram.base == 0x22000000ULL);
    static_assert(nano7::kSram.size == 256ULL * 1024ULL);
    static_assert(nano7::IsValidMemoryMap());

    assert(nano7::kDram.Contains(0x08000000ULL));
    assert(nano7::kDram.Contains(0x0BFFFFFFULL));
    assert(!nano7::kDram.Contains(0x0C000000ULL));
    assert(nano7::kDram.Contains(0x08000000ULL, 64ULL * 1024ULL * 1024ULL));
    assert(!nano7::kDram.Contains(0x08000000ULL, 64ULL * 1024ULL * 1024ULL + 1));
    assert(!nano7::kDram.Contains(0x08000000ULL, 0));

    const MemoryRegion adjacent{0x0C000000ULL, 0x1000ULL};
    const MemoryRegion intersecting{0x0BFFF000ULL, 0x2000ULL};
    assert(!nano7::kDram.Overlaps(adjacent));
    assert(nano7::kDram.Overlaps(intersecting));
    assert(!nano7::kDram.Overlaps(nano7::kBootRomWindow));

    const MemoryRegion empty{0x1000ULL, 0};
    const MemoryRegion wrapping{UINT64_MAX - 3, 8};
    assert(!empty.IsValid());
    assert(!wrapping.IsValid());
    assert(!wrapping.Contains(UINT64_MAX - 1, 4));
    assert(!wrapping.Overlaps(nano7::kDram));
    return 0;
}
