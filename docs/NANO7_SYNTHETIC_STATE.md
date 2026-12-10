# Nano 7G synthetic state model

Status: implemented as a deterministic host-side model and contract test only.
It does not boot RetailOS, emulate the real S5L8747 boot ROM, decode an Apple
snapshot, or replace a compatible device capture for the current NanoEmu
resume workflow.

## Why this exists

The NanoEmu resume path consumes captured DRAM, IRAM, an overlay, a torn-write
map, and a matching CPU context/resume recipe. Un1box can develop and test
interfaces for those concepts without pretending that zero-filled or invented
bytes are the original device state.

## Implemented components

- Synthetic DRAM: zero-initialized bounded memory using the research DRAM
  window. Reads and writes are range checked.
- Synthetic IRAM: separate zero-initialized bounded memory using the research
  SRAM window as a provisional integration region. This is not a verified
  hardware reset image.
- Sparse overlay: deterministic byte-addressed writes that can be applied to
  synthetic memory. Out-of-range writes fail.
- Dirty/torn-page map: tracks dirty/clean page flags at a configurable
  power-of-two page size. This is not a parser for the upstream torn-map file.
- CPU reset context: initializes a synthetic ARM register set with caller
  supplied PC, SP, and CPSR. It does not reconstruct real Nano7 CPU state.
- Synthetic bundle: groups these components and explicitly reports
  synthetic-hardware-state-model, never a RetailOS boot result.

## Deliberate limits

1. No fake RAM, IRAM, overlay, torn-map, context, or poke files are generated.
2. No Apple firmware, private capture, device secret, or third-party binary is
   embedded or uploaded.
3. The synthetic model is not passed to NanoEmu's real snapshot loader.
4. The current QEMU machine does not yet consume this model. A future adapter
   must be implemented only after the reset/ROM/peripheral contract is
   independently verified.
5. Firmware-only cold boot remains research work. A blank virtual disk and
   invented CPU registers cannot substitute for the missing RetailOS boot
   chain, storage metadata, firmware authentication, or hardware state.

## Tests

Portable/tests/Nano7SyntheticState.cpp verifies memory boundaries, zero
initialization, overlay application, dirty-page tracking, CPU reset values,
and allocation limits. Passing these tests does not mean NanoEmu or RetailOS boots.
