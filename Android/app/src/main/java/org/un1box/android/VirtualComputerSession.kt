package org.un1box.android

/**
 * Connection state shown by the in-app computer utility.
 *
 * A USB cable being attached is not proof that the guest is in Recovery or DFU.
 * Only a backend-confirmed boot mode may become a connected recovery/DFU session.
 */
internal enum class VirtualComputerSessionState {
    DISCONNECTED,
    WAITING_FOR_DEVICE,
    RECOVERY_CONNECTED,
    DFU_CONNECTED
}

internal data class GuestBootObservation(
    val mode: GuestBootMode,
    val backendConfirmed: Boolean,
    val usbAttached: Boolean
)

internal object VirtualComputerSessionRules {
    fun resolve(observation: GuestBootObservation): VirtualComputerSessionState {
        if (!observation.usbAttached) return VirtualComputerSessionState.DISCONNECTED
        if (!observation.backendConfirmed) return VirtualComputerSessionState.WAITING_FOR_DEVICE

        return when (observation.mode) {
            GuestBootMode.NORMAL -> VirtualComputerSessionState.WAITING_FOR_DEVICE
            GuestBootMode.RECOVERY -> VirtualComputerSessionState.RECOVERY_CONNECTED
            GuestBootMode.DFU -> VirtualComputerSessionState.DFU_CONNECTED
        }
    }

    fun canOpenUtility(state: VirtualComputerSessionState): Boolean =
        state == VirtualComputerSessionState.RECOVERY_CONNECTED ||
            state == VirtualComputerSessionState.DFU_CONNECTED
}
