package org.un1box.android

/** Board/build admission for guest boot-mode launch. Diagnostic USB identification is separate. */
internal object BootModePolicy {
    fun supportsRecovery(board: String?, build: String?): Boolean =
        (board == "n72ap" && build in setOf("7E18", "8C148")) ||
            (board == "k48ap" && build == "9B206")

    fun supportsDfu(board: String?, build: String?): Boolean =
        board == "n72ap" && build in setOf("7E18", "8C148")

    fun isN81RecoveryDiagnostic(board: String?, build: String?): Boolean =
        board == "n81ap" && build == "10B500"

    fun isN18RecoveryDiagnostic(board: String?, build: String?): Boolean =
        board == "n18ap" && build == "9B206"

    fun isRecoveryDiagnostic(board: String?, build: String?): Boolean =
        isN81RecoveryDiagnostic(board, build) || isN18RecoveryDiagnostic(board, build)
}
