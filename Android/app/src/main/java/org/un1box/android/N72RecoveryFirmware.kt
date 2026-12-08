package org.un1box.android

import java.io.File
import java.io.FileInputStream

/**
 * Uses the board-matched original IMG3 iBSS retained by FirmwareKit from the selected restore IPSW.
 * The decrypted iBSS.bin is a separate normal-boot payload and must not be sent to SecureROM.
 */
internal object N72RecoveryFirmware {
    // Build trigger: validate the retained N72 Recovery-stage firmware before device upload.
    private const val IMAGE_NAME = "iBSS.recovery.img3"
    private const val MAX_IMAGE_SIZE = 16L * 1024 * 1024

    fun imageFile(preparedBase: File): File = File(preparedBase, IMAGE_NAME)

    fun requireIbecAvailable(preparedBase: File): File = requireImg3(preparedBase, "iBEC.recovery.img3", "iBEC")
    fun requireRecoveryPicture(preparedBase: File): File = requireImg3(preparedBase, "recoverymode.img3", "Recovery picture")

    private fun requireImg3(preparedBase: File, name: String, stage: String): File {
        val file = File(preparedBase, name)
        check(file.isFile && file.length() in 20L..MAX_IMAGE_SIZE) {
            "The prepared N72/7E18 signed Recovery $stage is missing. Re-prepare the device from iPod2,1_3.1.3_7E18_Restore.ipsw."
        }
        val header = ByteArray(4)
        FileInputStream(file).use { input ->
            check(input.read(header) == 4) { "The prepared N72 Recovery $stage is truncated." }
        }
        val standard = header.contentEquals(byteArrayOf(0x49, 0x6d, 0x67, 0x33))
        val littleEndian = header.contentEquals(byteArrayOf(0x33, 0x67, 0x6d, 0x49))
        check(standard || littleEndian) {
            "The prepared Recovery $stage is not an IMG3 container; refusing to upload a decrypted raw payload."
        }
        AppLog.i("[recovery-firmware] Using FirmwareKit-retained N72/7E18 IMG3 $stage: ${file.absolutePath}, bytes=${file.length()}")
        val first = header.joinToString(" ") { "%02X".format(it) }
        AppLog.i("[recovery-firmware] prepared Recovery $stage IMG3 header: $first")
        return file
    }

    fun requireAvailable(preparedBase: File): File =
        requireImg3(preparedBase, IMAGE_NAME, "iBSS")
}
