package org.un1box.android

import java.io.File
import java.io.FileInputStream

/**
 * Uses the board-matched original IMG3 iBSS retained by FirmwareKit from the selected restore IPSW.
 * The decrypted iBSS.bin is a separate normal-boot payload and must not be sent to SecureROM.
 */
internal object N72RecoveryFirmware {
    private const val IMAGE_NAME = "iBSS.recovery.img3"
    private const val MAX_IMAGE_SIZE = 16L * 1024 * 1024

    fun imageFile(preparedBase: File): File = File(preparedBase, IMAGE_NAME)

    fun requireAvailable(preparedBase: File): File {
        val file = imageFile(preparedBase)
        check(file.isFile && file.length() in 20L..MAX_IMAGE_SIZE) {
            "The prepared N72/7E18 signed Recovery iBSS is missing. Prepare the device again from iPod2,1_3.1.3_7E18_Restore.ipsw."
        }
        val header = ByteArray(4)
        FileInputStream(file).use { input ->
            check(input.read(header) == 4) { "The prepared N72 Recovery iBSS is truncated." }
        }
        val standard = header.contentEquals(byteArrayOf(0x49, 0x6d, 0x67, 0x33))
        val littleEndian = header.contentEquals(byteArrayOf(0x33, 0x67, 0x6d, 0x49))
        check(standard || littleEndian) {
            "The prepared Recovery iBSS is not an IMG3 container; refusing to upload a decrypted raw payload."
        }
        AppLog.i("[recovery-firmware] Using FirmwareKit-retained N72/7E18 IMG3: ${file.absolutePath}, bytes=${file.length()}")
        val first = header.joinToString(" ") { "%02X".format(it) }
        AppLog.i("[recovery-firmware] prepared recovery iBSS IMG3 header: $first")
        return file
    }
}
