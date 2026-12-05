package org.un1box.android

import android.content.Context
import android.system.Os
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

/** Keeps the verified N72/7E18 iBSS after the large IPSW is discarded after device import. */
internal object N72RecoveryFirmware {
    private const val IMAGE_NAME = "n72ap-7E18-iBSS.img3"
    private const val EXPECTED_SHA1 = N72IbsSExtractor.EXPECTED_SHA1

    fun imageFile(context: Context): File =
        File(File(context.filesDir, "recovery-firmware"), IMAGE_NAME)

    fun stage(context: Context, ipsw: File): File {
        val extracted = N72IbsSExtractor.extract(ipsw, File(context.cacheDir, "recovery-ibss-stage"))
        val target = imageFile(context)
        val directory = target.parentFile ?: error("Recovery firmware directory is unavailable")
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create Recovery firmware directory" }
        val temporary = File.createTempFile("n72-ibss-", ".tmp", directory)
        try {
            FileInputStream(extracted.file).use { input ->
                FileOutputStream(temporary).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            check(sha1(temporary) == EXPECTED_SHA1) { "Staged N72 iBSS failed its SHA-1 check" }
            Os.rename(temporary.absolutePath, target.absolutePath)
            check(target.isFile && sha1(target) == EXPECTED_SHA1) { "Published N72 iBSS failed verification" }
            return target
        } finally {
            temporary.delete()
            extracted.file.delete()
        }
    }

    fun requireAvailable(context: Context): File {
        val file = imageFile(context)
        check(file.isFile && file.length() in 1..(32L * 1024L * 1024L)) {
            "The verified N72/7E18 iBSS has not been retained yet. Re-import the iPod touch 2G iOS 3.1.3 (7E18) firmware once."
        }
        check(sha1(file) == EXPECTED_SHA1) { "The retained N72 iBSS failed its SHA-1 check; re-import the verified IPSW." }
        return file
    }

    private fun sha1(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
