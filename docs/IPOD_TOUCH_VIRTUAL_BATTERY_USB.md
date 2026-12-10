# iPod touch Virtual Battery and Computer Connection

This feature is for the emulated iPod touch guest only. It must never change or spoof the physical Android host battery state, and it must not claim that a real USB connection exists when there is only an in-app simulation.

## Supported targets

- iPod touch 3G (iPod3,1 / n18ap), with the currently documented tested profile iOS 4.2.1.
- iPod touch 4G (iPod4,1 / n81ap), with the currently documented tested profile iOS 6.1.6; iOS 6.1.3 can be enabled when its prepared firmware profile is present.
- Both generations use the classic 30-pin dock-connector visual in the simulated accessory scene. Preserve existing device-specific boot paths. Do not route these devices through the iPod touch 2G recovery path.

## Feature model

Implement a host-side virtual accessory controller with explicit state:

- Battery level: integer 0..100, default 72.
- Charging: boolean, default false.
- External power: boolean, derived from charging.
- Charger plug state: unplugged, plug-aligning, plugged-in, or disconnecting.
- Charger presentation: original-style wall adapter, cable, and 30-pin dock connector rendered as an in-app 3D/2D interactive accessory scene.
- USB mode: disconnected, recovery, or connected.
- Computer session: disconnected, waiting-for-device, paired, or closed.
- Device family/build identity: read from the selected prepared guest; never infer it from the host Android phone.

The model must be persisted per emulated device record, not globally across all guests.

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

## Virtual computer connection

Add a computer-connection panel inside Un1box:
1. User chooses "Enter Recovery" for the selected emulated iPod touch.
2. The emulator requests the supported recovery transition for that board/build and waits for the guest's reported recovery state.
3. Only after recovery is confirmed, enable "Connect to computer".
4. Pressing it opens an in-app desktop-style utility window inspired by the workflow of Legacy iOS Kit (original design, not copied branding/assets).
5. The utility identifies the emulated device, board, firmware build, and virtual transport state.
6. Provide only operations actually implemented by the emulator transport. Unsupported actions must be disabled with an explanation.
7. "Disconnect" closes the virtual session and returns the emulator to its prior safe state.

The virtual computer session must be clearly labelled as simulated/in-app. It must not pretend that a physical USB cable or an external computer is connected. Real host USB support, if added later, must be a separate explicitly authorized transport.

## Architecture boundaries

- UI: Compose panel/window, independent of the guest display renderer.
- State: per-device persisted virtual accessory state.
- Guest interface: narrow typed commands for battery/charging and recovery status.
- Native/QEMU: board-specific implementation; reject unsupported board/build combinations.
- Tests: pure state-machine tests, serialization tests, board capability tests, recovery transition tests, and UI state tests.

## Acceptance criteria

- Battery slider clamps to 0..100 and survives app restart per device.
- Charging indicator is visible in Un1box and guest status only when the guest battery backend acknowledges the state.
- Changing one device's battery never changes another device.
- 3G and 4G capability is checked independently; unsupported states are not silently accepted.
- Charger scene shows a recognizable adapter, cable, and 30-pin plug; manual drag and one-tap connection both produce the same validated plug-in event.
- Unplugging animates removal and clears charging only after backend acknowledgment.
- Rapid/repeated taps and interrupted animations cannot send duplicate power events.
- Recovery button does not claim success until the guest reports recovery.
- Connect button is disabled until recovery is confirmed.
- Utility window shows the selected guest identity and a truthful virtual-transport status.
- Disconnect cleans up the session without stopping or corrupting guest storage.
- No feature changes the physical Android battery indicator or claims a real USB connection.

## Implementation order

1. Inspect and extend the existing QEMU board capabilities for n18ap and n81ap.
2. Add the virtual accessory state model and unit tests.
3. Add the board-specific guest battery/charging interface.
4. Add recovery-state reporting and the virtual transport state machine.
5. Build the Compose charger interaction, battery controls, and desktop-style utility window.
6. Run Kotlin/native tests and Android ARM64 CI; test on both guest families.
