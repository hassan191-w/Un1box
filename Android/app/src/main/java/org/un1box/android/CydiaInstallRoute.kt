package org.un1box.android

/**
 * Selects the transport family for the legacy-device Cydia workflow.
 *
 * This is only a device/firmware routing decision. It does not claim that a
 * jailbreak payload, physical USB transport, or Cydia installation is available.
 */
internal enum class CydiaInstallTransport {
    NORMAL_KBOOT,
    RECOVERY,
}

internal data class CydiaInstallTarget(
    val model: String,
    val firmware: String,
    val board: String,
    val build: String,
    val product: String,
    val transport: CydiaInstallTransport,
)

internal object CydiaInstallRoute {
    fun resolve(board: String?, build: String?, product: String?): CydiaInstallTarget? {
        val b = board?.trim()?.lowercase() ?: return null
        val v = build?.trim() ?: return null
        val p = product?.trim() ?: return null

        return when {
            b == "n81ap" && p == "iPod4,1" && v == "10B500" ->
                target("iPod touch 4G", "iOS 6.1.6", b, v, p, CydiaInstallTransport.NORMAL_KBOOT)
            b == "n81ap" && p == "iPod4,1" && v == "10B329" ->
                target("iPod touch 4G", "iOS 6.1.3", b, v, p, CydiaInstallTransport.NORMAL_KBOOT)
            b == "n18ap" && p == "iPod3,1" && v == "9B206" ->
                target("iPod touch 3G", "iOS 5.1.1", b, v, p, CydiaInstallTransport.NORMAL_KBOOT)
            b == "k48ap" && p == "iPad1,1" && v == "9B206" ->
                target("iPad 1", "iOS 5.1.1", b, v, p, CydiaInstallTransport.RECOVERY)
            b == "n72ap" && p == "iPod2,1" && v == "7E18" ->
                target("iPod touch 2G", "iOS 3.1.3", b, v, p, CydiaInstallTransport.RECOVERY)
            b == "n72ap" && p == "iPod2,1" && v == "8C148" ->
                target("iPod touch 2G", "iOS 4.2.1", b, v, p, CydiaInstallTransport.RECOVERY)
            else -> null
        }
    }

    private fun target(
        model: String,
        firmware: String,
        board: String,
        build: String,
        product: String,
        transport: CydiaInstallTransport,
    ) = CydiaInstallTarget(model, firmware, board, build, product, transport)
}
