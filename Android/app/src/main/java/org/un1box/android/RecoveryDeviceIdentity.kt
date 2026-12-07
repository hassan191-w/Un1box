package org.un1box.android

/** A passive USB identity observed from libirecovery; it never starts or changes a boot mode. */
internal data class RecoveryDeviceIdentity(
    val model: String,
    val firmware: String,
    val cpid: String,
    val product: String,
    val pid: String,
    val mode: String,
    val diagnosticOnly: Boolean = true,
)

internal fun identifyN81RecoveryDevice(board: String?, build: String?, output: String): RecoveryDeviceIdentity? {
    if (!BootModePolicy.isN81RecoveryDiagnostic(board, build)) return null
    val fields = output.lineSequence().mapNotNull { line ->
        val split = line.split(":", limit = 2)
        if (split.size != 2) null else split[0].trim().uppercase() to split[1].trim()
    }.toMap()
    if (!fields["MODE"].equals("Recovery", ignoreCase = true)) return null
    if (!fields["CPID"].equals("0x8930", ignoreCase = true)) return null
    if (!fields["PRODUCT"].equals("iPod4,1", ignoreCase = true)) return null
    if (!fields["PID"].equals("0x1281", ignoreCase = true)) return null
    return RecoveryDeviceIdentity(
        model = "iPod touch 4G",
        firmware = "iOS 6.1.6",
        cpid = "0x8930",
        product = "iPod4,1",
        pid = "0x1281",
        mode = "Recovery",
    )
}

internal fun identifyN18RecoveryDevice(board: String?, build: String?, output: String): RecoveryDeviceIdentity? {
    if (!BootModePolicy.isN18RecoveryDiagnostic(board, build)) return null
    val fields = output.lineSequence().mapNotNull { line ->
        val split = line.split(":", limit = 2)
        if (split.size != 2) null else split[0].trim().uppercase() to split[1].trim()
    }.toMap()
    if (!fields["MODE"].equals("Recovery", ignoreCase = true)) return null
    if (!fields["CPID"].equals("0x8922", ignoreCase = true)) return null
    if (!fields["PRODUCT"].equals("iPod3,1", ignoreCase = true)) return null
    if (!fields["PID"].equals("0x1281", ignoreCase = true)) return null
    return RecoveryDeviceIdentity(
        model = "iPod touch 3G",
        firmware = "iOS 5.1.1",
        cpid = "0x8922",
        product = "iPod3,1",
        pid = "0x1281",
        mode = "Recovery",
    )
}

internal fun identifyRecoveryDiagnosticDevice(board: String?, build: String?, output: String): RecoveryDeviceIdentity? =
    identifyN81RecoveryDevice(board, build, output) ?: identifyN18RecoveryDevice(board, build, output)
