package org.un1box.android

/** The UI host's narrow bridge to the virtual guest USB cable; no Android USB access. */
internal interface VirtualUsbHost {
    fun setVirtualUsbConnection(attached: Boolean): String
}

/** Boot modes are guest states, not UI labels. */
internal enum class GuestBootMode { NORMAL, RECOVERY, DFU }

internal data class GuestBootCapabilities(
    val board: String,
    val normal: Boolean,
    val recovery: Boolean,
    val dfu: Boolean,
    val explanation: String
) {
    fun supports(mode: GuestBootMode): Boolean = when (mode) {
        GuestBootMode.NORMAL -> normal
        GuestBootMode.RECOVERY -> recovery
        GuestBootMode.DFU -> dfu
    }
}

/**
 * The Android portable runtime currently exposes normal kboot startup, but no typed
 * Recovery/DFU transition or mode-readback API. Keep those controls unavailable until
 * the QEMU/kboot backend can confirm the real guest state.
 */
internal object GuestBootCapabilityProfiles {
    fun forBoard(board: String?): GuestBootCapabilities = when (board) {
        "n18ap", "n81ap" -> GuestBootCapabilities(
            board = board.orEmpty(),
            normal = true,
            recovery = false,
            dfu = false,
            explanation = "This kboot engine build exposes normal startup only; Recovery and DFU need guest-mode backend support."
        )
        else -> GuestBootCapabilities(
            board = board.orEmpty(),
            normal = false,
            recovery = false,
            dfu = false,
            explanation = "No boot-mode profile is registered for this board."
        )
    }
}

internal object VirtualPowerRules {
    fun clampLevel(level: Int): Int = level.coerceIn(0, 100)
    /** Runtime battery API: 1 = charging, 2 = explicitly not charging. */
    fun chargingValue(pluggedIn: Boolean): Int = if (pluggedIn) 1 else 2
    fun supportsCharger(board: String?): Boolean = board == "n18ap" || board == "n81ap"
    /** The current QEMU N18 D1755 model accepts charging; N81's D1815 profile has no charger model yet. */
    fun supportsCharging(board: String?): Boolean = board == "n18ap"
}
