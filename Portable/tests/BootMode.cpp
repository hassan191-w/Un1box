#include "../src/BootMode.hpp"
#include <cassert>

int main() {
    using lt::boot_mode_supported;
    assert(boot_mode_supported("n72ap", "iboot", "normal"));
    assert(boot_mode_supported("n72ap", "iboot", "recovery"));
    assert(boot_mode_supported("n72ap", "iboot", "dfu"));
    assert(boot_mode_supported("n72ap", "bootrom", "dfu"));
    assert(boot_mode_supported("k48ap", "iboot", "recovery"));
    assert(!boot_mode_supported("k48ap", "kboot", "recovery"));
    assert(!boot_mode_supported("k48ap", "iboot", "dfu"));
    assert(!boot_mode_supported("n18ap", "kboot", "recovery"));
    assert(!boot_mode_supported("n18ap", "kboot", "dfu"));
    assert(boot_mode_supported("n81ap", "kboot", "normal"));
    assert(!boot_mode_supported("n81ap", "kboot", "recovery"));
    assert(!boot_mode_supported("n81ap", "kboot", "dfu"));
    assert(!boot_mode_supported("n72ap", "iboot", "unknown"));
    return 0;
}