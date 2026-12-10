#include "../src/Nano7SyntheticState.hpp"
#include <cassert>
#include <cstdint>
#include <stdexcept>
#include <string>
#include <vector>
int main() {
    using namespace nano7;
    SyntheticSnapshotModel model;
    assert(model.dram.size()==64U*1024U*1024U);
    assert(model.iram.size()==256U*1024U);
    assert(model.dram.IsZeroInitialized() && model.iram.IsZeroInitialized());
    assert(!SyntheticSnapshotModel::IsRetailOsBootEvidence());
    assert(std::string(SyntheticSnapshotModel::Mode())=="synthetic-hardware-state-model");
    const std::uint8_t bytes[]={0x10,0x20,0x30,0x40};
    assert(model.dram.Write(kDram.base+0x100,bytes,sizeof(bytes)));
    std::uint8_t out[4]={};
    assert(model.dram.Read(kDram.base+0x100,out,sizeof(out)));
    for (std::size_t i=0;i<4;++i) assert(out[i]==bytes[i]);
    assert(!model.dram.Read(kDram.base-1,out,1));
    assert(!model.dram.Write(kDram.base+kDram.size,bytes,1));
    assert(!model.dram.Read(kDram.base,nullptr,1));
    assert(!model.dram.Write(kDram.base,nullptr,1));
    assert(model.overlay.Write(kDram.base+0x101,{0xAA,0xBB,0xCC}));
    assert(model.overlay.byte_count()==3);
    assert(model.overlay.Apply(model.dram));
    assert(model.dram.Read(kDram.base+0x100,out,4));
    assert(out[0]==0x10 && out[1]==0xAA && out[2]==0xBB && out[3]==0xCC);
    SyntheticOverlay invalid;
    assert(invalid.Write(kDram.base+kDram.size,{0x01}));
    assert(!invalid.Apply(model.dram));
    model.torn_map.MarkDirty(kDram.base+0x100);
    assert(model.torn_map.IsDirty(kDram.base+0x100));
    assert(model.torn_map.IsDirty(kDram.base+0xFFF));
    assert(!model.torn_map.IsDirty(kDram.base+0x1000));
    model.torn_map.MarkClean(kDram.base+0x100);
    assert(!model.torn_map.IsDirty(kDram.base+0x100));
    assert(model.torn_map.tracked_page_count()==1);
    model.cpu.Reset(0x08000000U,0x0BFFF000U);
    assert(model.cpu.initialized && model.cpu.registers[15]==0x08000000U);
    assert(model.cpu.registers[13]==0x0BFFF000U && model.cpu.cpsr==0xD3U);
    assert(model.cpu.registers[0]==0);
    model.cpu.Reset(0x08001000U,0x0BFFE000U,0x13U);
    assert(model.cpu.registers[15]==0x08001000U && model.cpu.registers[13]==0x0BFFE000U);
    assert(model.cpu.cpsr==0x13U);
    bool oversized=false;
    try { SyntheticMemory bad(kDram,1024); } catch(const std::invalid_argument&) { oversized=true; }
    assert(oversized);
    bool bad_pages=false;
    try { SyntheticDirtyPageMap bad(3000); } catch(const std::invalid_argument&) { bad_pages=true; }
    assert(bad_pages);
    return 0;
}
