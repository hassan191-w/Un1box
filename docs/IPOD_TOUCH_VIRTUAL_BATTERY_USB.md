# iPod touch Virtual Battery and Computer Connection

This feature is for the emulated iPod touch guest only. It must never change or spoof the physical Android host battery state, and it must not claim that a real USB connection exists when there is only an in-app simulation.

## Current implementation status (2026-12-10)

Implemented on this branch:
- The charger scene is reachable from the Home session dock and fullscreen menu for n18ap and n81ap.
- The 30-pin plug supports finger-drag connection and one-tap animated connection, plus unplug.
- Battery percentage is stored per emulated device record and sent through the existing QEMU battery drive.
- The portable runtime now exposes the QEMU virtual `usb-attached` cable control through JNI and Binder. The charger scene explicitly sets cable state on open, connect, restore, and unplug. This changes only the emulated guest, never Android USB hardware.
- The UI reports charging only for n18ap, whose current QEMU board model exposes `battery-charging` and `usb-attached`. For n81ap it can set the battery level and cable presence, but shows a cable-connected state rather than a charging bolt.

Board-specific limitation:
- N18AP's QEMU board documentation records runtime `battery-level`, `battery-charging`, and `usb-attached` support: [qemu-ios N18 board notes](https://github.com/samhenrigold/qemu-ios/blob/5cf978107abc26e3a5cb60996b964c0ad39424ef/docs/n18/README.md).
- N81AP exposes battery level and cable presence, but its current board profile is documented as a PMU-only battery with no charger-current model: [qemu-ios N81 board notes](https://github.com/samhenrigold/qemu-ios/blob/5cf978107abc26e3a5cb60996b964c0ad39424ef/docs/n81/README.md). The scene can attach its virtual cable and set its level, but must not show a charging bolt until the QEMU model is extended and tested.

Recovery/DFU and computer utility:
- Recovery and DFU are not implemented for n18ap or n81ap yet. The app's existing `recoverStart` means recovery of retained emulator state; it is not the guest's iBoot Recovery Mode. N18 currently boots directly through FirmwareKit KBoot (without iBoot); N81 also boots through KBoot and its board notes state that iBoot startup is not implemented. A real guest Recovery/DFU path therefore needs QEMU boot-chain work, not a Compose-only screen.
- The current app deliberately does not advertise those modes as working. The in-app desktop utility window is also not implemented yet.
- The new Kotlin capability tests are committed, but no Android build or test run has been verified for this branch in this session.

## Virtual computer session safety gate

A dedicated pure-Kotlin session resolver now separates three different facts:
- The virtual dock cable is attached.
- The guest boot mode has been confirmed by the emulator backend.
- The desktop utility is allowed to open.

A cable-only connection, an unconfirmed mode, or a normal KBoot guest resolves to `WAITING_FOR_DEVICE`; it cannot open the Recovery/DFU utility. The utility becomes eligible only after the backend confirms Recovery or DFU and the virtual cable is attached. Unplugging always resolves to `DISCONNECTED`.

This is deliberately a safety gate, not a claim that Recovery/DFU now boots. The current JNI/portable runtime still has no boot-mode transition or readback API, so no UI action can yet produce a confirmed Recovery/DFU observation.

## Desktop-style virtual computer utility

An original Compose desktop-style companion window is now present in `VirtualComputerUtility.kt`. It displays the emulated device identity, virtual cable state, detected mode, and tool availability. Recovery and DFU assistants are gated independently by the confirmed session state; firmware restore stays locked until a real restore backend exists.

The UI is intentionally a reusable component and is not wired to a fake mode selector. The Android runtime currently cannot report a confirmed Recovery/DFU observation, so the component cannot truthfully be opened as a live Recovery/DFU session yet. This avoids a cosmetic screen being mistaken for a functioning restore tool.

## Boot-chain findings

The upstream QEMU board notes clarify why the two targets need different work:
- **n18ap:** iOS 4.2.1 currently enters the kernel through FirmwareKit KBoot, described by the board notes as an iBoot stand-in. KBoot boots the existing system; it does not provide a real iBoot Recovery/DFU transition.
- **n81ap:** the current profile also enters through KBoot. Its board notes explicitly state that nothing runs through iBoot yet; the real NAND boot blocks and LLB/iBoot path are still outstanding.
- Therefore, the next genuine implementation step is a board-specific boot-chain backend that can load and verify the appropriate boot-stage images, report the resulting guest mode, and expose a virtual USB enumeration identity. It must not infer Recovery/DFU from a UI selection or cable state.

## Supported targets

- iPod touch 3G (iPod3,1 / n18ap), with the currently documented tested profile iOS 4.2.1.
- iPod touch 4G (iPod4,1 / n81ap), with the currently documented tested profile iOS 6.1.6; iOS 6.1.3 can be enabled when its prepared firmware profile is present.
- Both generations use the classic 30-pin dock-connector visual in the simulated accessory scene.
- Both devices currently use the project's kboot-based normal boot path. Preserve that path; do not route them through the iPod touch 2G recovery implementation.

## Feature model

Implement a host-side virtual accessory controller with explicit state:

- Battery level: integer 0..100, default 80.
- Charging: boolean, default false.
- External power: boolean, derived from charging.
- Charger plug state: unplugged, plug-aligning, plugged-in, or disconnecting.
- Charger presentation: original-style wall adapter, cable, and 30-pin dock connector rendered as an in-app 3D/2D interactive accessory scene.
- Boot/USB mode: normal, recovery, DFU, or transitioning.
- Computer session: disconnected, waiting-for-device, recovery-connected, DFU-connected, or closed.
- Device family/build identity: read from the selected prepared guest; never infer it from the host Android phone.

The model must be persisted per emulated device record, not globally across all guests.

## Kboot integration and mode separation

Keep kboot as the shared existing boot path for normal startup on n18ap and n81ap. Do not replace it or fork a second full emulator merely to add Recovery/DFU.

Add a typed `BootModeController` above the existing kboot integration. It should accept explicit requests for Normal, Recovery, and DFU, consult a per-board capability profile, and report transitions only after the backend confirms the resulting state.

- The controller must distinguish the normal kboot guest from Recovery and DFU. A UI label or a changed display alone is not a mode transition.
- First inspect the existing kboot interface and board profiles to determine whether it can start or transition a guest into Recovery/DFU and report those states.
- If kboot already exposes a supported entry path, adapt it through the controller without duplicating the boot implementation.
- If kboot supports only normal startup, keep it responsible for normal mode and add a narrow, separate virtual boot-mode/USB-state backend for Recovery and DFU. This backend must integrate with the same selected guest identity and lifecycle; it must not pretend that an unsupported kboot command exists.
- Define capabilities independently for n18ap and n81ap. Do not infer that support for one board means support for the other.
- Recovery must provide the appropriate guest recovery presentation and a Recovery identity to the virtual computer transport.
- DFU must provide a black guest display and a distinct DFU identity/state to the virtual computer transport. It must not be represented as Recovery with a different label.
- If a real guest-level Recovery/DFU implementation is not available for a board/build, expose the feature as unsupported or clearly label any UI-only preview as a preview. Never report it as a working boot mode.
- Keep the computer connection in-app and virtual. Do not add physical-device flashing, exploit, or host USB actions as part of this feature.

## Original-style charger interaction

When the user taps **Connect charger**, open a dedicated accessory scene that visually represents a classic iPod charger: a compact wall adapter, cable, and 30-pin dock plug. Use an original implementation and artwork; do not copy Apple logos, proprietary product renders, or third-party utility assets.

The plug interaction must support both input styles:
1. **Manual plug-in:** the user drags the connector with a finger toward the iPod's 30-pin port. Show alignment feedback; when it reaches the valid port target, animate it seating into the port and transition to plugged-in.
2. **One-tap plug-in:** tapping the connector (or a clearly labelled Auto-connect action) animates the same connector movement into the port. It must not simply flip a charging switch without showing the plug-in action.

When plugged in, show the cable physically attached in the scene, a subtle connection confirmation, and the charging bolt/state. The emulated guest's battery/charging status changes only after its virtual battery backend acknowledges the plug event. Manual unplugging by dragging the connector away, or tapping **Unplug**, animates removal and sends the corresponding unplug event. Repeated taps and interrupted animations must not create duplicate or contradictory power events.

The adapter/cable may have a small optional information view, but do not claim exact electrical specifications or original-hardware behavior unless verified. The scene is a simulation; it never controls the Android phone's real battery or asserts that a physical charger is attached.

## Battery controls

Add an in-app device controls panel with:
- A 0..100 slider and numeric percentage.
- A charging status derived from the virtual charger connection, not an unrelated toggle.
- A visual battery indicator with a charging bolt only when the guest backend acknowledges charging.
- Reset-to-default action.

Changes affect only the emulated guest's virtual power/battery device. The UI must not imply that Android's real battery percentage or charging state has changed. Do not implement charging as an accelerated timer; keep it deterministic for testing.

The guest-facing battery status must be supplied through a device-model/guest-service interface appropriate to the selected iPod board. If the existing QEMU board has no battery/PMU model, add a board-specific virtual PMU/battery device and tests; do not merely draw an icon over the guest display and call it functional.

## Recovery and DFU modes

Provide separate, clearly labelled controls for **Enter Recovery** and **Enter DFU** for both supported iPod touch families. Also provide a return-to-normal/boot action only where the board/build backend supports it.

- Recovery is a distinct guest boot/USB state. The guest display should show the appropriate recovery presentation for that device/build, and the virtual computer utility should identify it as Recovery.
- DFU is a separate low-level guest state, not a renamed Recovery state. Its guest display remains black, while the virtual transport reports the DFU identity/state to the in-app computer utility.
- A mode transition is asynchronous: show a transitioning state, request the board-specific guest transition, and wait for an authoritative emulator/backend acknowledgment before showing success.
- If a board/build combination does not implement a mode, disable its control and explain why. Never fake support by changing only a label or drawing a recovery/DFU screen over a normally running guest.
- Recovery and DFU must be independently tested on iPod touch 3G (n18ap) and iPod touch 4G (n81ap); do not assume identical boot paths or capabilities.
- The UI must make it clear that these are modes of the emulated iPod, not the physical Android phone.

## Virtual computer connection

Add a computer-connection panel inside Un1box:
1. User selects Recovery or DFU for the selected emulated iPod touch.
2. The emulator requests the supported transition and waits for the guest/backend to report the exact selected mode.
3. Only after that mode is confirmed, enable **Connect to computer**.
4. Pressing it opens an in-app desktop-style utility window inspired by the workflow of Legacy iOS Kit (original design, not copied branding/assets).
5. The utility identifies the emulated device, board, firmware build, and exact virtual transport state (Recovery or DFU).
6. Provide only operations actually implemented by the emulator transport. Unsupported actions must be disabled with an explanation.
7. **Disconnect** closes the virtual session. It must not silently change the guest boot mode; a separate supported mode-exit action handles that.

The virtual computer session must be clearly labelled as simulated/in-app. It must not pretend that a physical USB cable or an external computer is connected. Real host USB support, if added later, must be a separate explicitly authorized transport.

## Architecture boundaries

- UI: Compose panel/window, independent of the guest display renderer.
- State: per-device persisted virtual accessory and boot-mode state.
- Guest interface: narrow typed commands for battery/charging, Recovery, DFU, and authoritative mode/status reporting.
- Native/QEMU/kboot integration: board-specific implementation; reject unsupported board/build combinations.
- Tests: pure state-machine tests, serialization tests, board capability tests, Recovery/DFU transition tests, virtual USB identity tests, and UI state tests.

## Acceptance criteria

- Battery slider clamps to 0..100 and survives app restart per device.
- Charging indicator is visible in Un1box and guest status only when the guest battery backend acknowledges the state.
- Changing one device's battery never changes another device.
- 3G and 4G capability is checked independently; unsupported states are not silently accepted.
- Charger scene shows a recognizable adapter, cable, and 30-pin plug; manual drag and one-tap connection both produce the same validated plug-in event.
- Unplugging animates removal and clears charging only after backend acknowledgment.
- Rapid/repeated taps and interrupted animations cannot send duplicate power events.
- Kboot normal boot remains unchanged for both supported targets.
- Recovery and DFU are separate controls and separate backend states, independently capability-checked for both device families.
- Recovery shows its supported guest presentation; DFU keeps the guest display black and reports DFU through the virtual transport.
- A mode is never reported as entered until the emulator/backend acknowledges it.
- Connect button is disabled until the selected Recovery or DFU state is confirmed.
- Utility window shows the selected guest identity and exact truthful virtual-transport status.
- Disconnect closes only the virtual computer session and does not corrupt guest storage or silently leave/change boot mode.
- No feature changes the physical Android battery indicator or claims a real USB connection.

## Implementation order

1. Inspect the existing kboot interface and board-specific startup paths for n18ap and n81ap.
2. Define per-board Normal/Recovery/DFU capability profiles without changing the existing normal boot.
3. Add virtual accessory and boot-mode state models with unit tests.
4. Add supported guest battery/charging and Recovery/DFU status interfaces.
5. Add authoritative mode reporting and virtual transport state machine.
6. Build the Compose charger interaction, battery controls, Recovery/DFU controls, and desktop-style utility window.
7. Run Kotlin/native tests and Android ARM64 CI; test both modes independently on both guest families.
