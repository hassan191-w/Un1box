#pragma once
#include "Nano7MemoryMap.hpp"
#include <array>
#include <cstddef>
#include <cstdint>
#include <map>
#include <stdexcept>
#include <string>
#include <vector>
namespace nano7 {
// Deterministic synthetic model only. Not a decoded device capture, firmware,
// boot ROM, or RetailOS-compatible snapshot.
class SyntheticMemory {
public:
    explicit SyntheticMemory(MemoryRegion region, std::size_t maximum_backing_bytes = 64U * 1024U * 1024U) : region_(region) {
        if (!region_.IsValid() || region_.size > maximum_backing_bytes ||
            region_.size > static_cast<std::uint64_t>(static_cast<std::size_t>(-1)))
            throw std::invalid_argument("invalid or oversized synthetic memory region");
        bytes_.assign(static_cast<std::size_t>(region_.size), 0);
    }
    const MemoryRegion& region() const { return region_; }
    std::size_t size() const { return bytes_.size(); }
    bool IsZeroInitialized() const { for (auto b : bytes_) if (b != 0) return false; return true; }
    bool Read(std::uint64_t address, std::uint8_t* out, std::size_t length) const {
        if (!out || !region_.Contains(address, length)) return false;
        const auto offset = static_cast<std::size_t>(address - region_.base);
        for (std::size_t i=0;i<length;++i) out[i]=bytes_[offset+i];
        return true;
    }
    bool Write(std::uint64_t address, const std::uint8_t* in, std::size_t length) {
        if (!in || !region_.Contains(address, length)) return false;
        const auto offset = static_cast<std::size_t>(address - region_.base);
        for (std::size_t i=0;i<length;++i) bytes_[offset+i]=in[i];
        return true;
    }
private:
    MemoryRegion region_;
    std::vector<std::uint8_t> bytes_;
};
class SyntheticOverlay {
public:
    bool Write(std::uint64_t address, const std::vector<std::uint8_t>& bytes) {
        if (bytes.empty() || address > UINT64_MAX - bytes.size()) return false;
        for (std::size_t i=0;i<bytes.size();++i) writes_[address+i]=bytes[i];
        return true;
    }
    bool Apply(SyntheticMemory& memory) const {
        for (const auto& e:writes_) if (!memory.region().Contains(e.first)) return false;
        for (const auto& e:writes_) if (!memory.Write(e.first,&e.second,1)) return false;
        return true;
    }
    std::size_t byte_count() const { return writes_.size(); }
private:
    std::map<std::uint64_t,std::uint8_t> writes_;
};
class SyntheticDirtyPageMap {
public:
    explicit SyntheticDirtyPageMap(std::uint32_t page_size=4096) : page_size_(page_size) {
        if (!page_size_ || (page_size_ & (page_size_-1)) != 0)
            throw std::invalid_argument("page size must be a nonzero power of two");
    }
    void MarkDirty(std::uint64_t address) { pages_[address/page_size_]=true; }
    void MarkClean(std::uint64_t address) { pages_[address/page_size_]=false; }
    bool IsDirty(std::uint64_t address) const {
        const auto it=pages_.find(address/page_size_);
        return it!=pages_.end() && it->second;
    }
    std::size_t tracked_page_count() const { return pages_.size(); }
private:
    std::uint32_t page_size_;
    std::map<std::uint64_t,bool> pages_;
};
struct SyntheticCpuContext {
    std::array<std::uint32_t,16> registers{};
    std::uint32_t cpsr=0;
    bool initialized=false;
    void Reset(std::uint32_t pc,std::uint32_t sp,std::uint32_t status=0xD3U) {
        registers.fill(0); registers[13]=sp; registers[15]=pc; cpsr=status; initialized=true;
    }
};
struct SyntheticSnapshotModel {
    SyntheticMemory dram;
    SyntheticMemory iram;
    SyntheticOverlay overlay;
    SyntheticDirtyPageMap torn_map;
    SyntheticCpuContext cpu;
    SyntheticSnapshotModel() : dram(kDram), iram(kSram), torn_map(4096) {}
    static constexpr const char* Mode() { return "synthetic-hardware-state-model"; }
    static constexpr bool IsRetailOsBootEvidence() { return false; }
};
} // namespace nano7
