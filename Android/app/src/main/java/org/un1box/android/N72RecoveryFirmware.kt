package org.un1box.android

import android.content.Context
import android.system.Os
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Retains the dedicated 7E18 Recovery iBSS image.
 *
 * Important: this is NOT the iBSS component in the main restore IPSW's BuildManifest.
 * Older S5L8720 devices use Apple's separate x12222100_Recovery.ipsw image.
 */
internal object N72RecoveryFirmware {
    private const val IMAGE_NAME = "n72ap-7E18-iBSS.img3"
    private const val EXPECTED_SHA1 = "6e4a1edc0316d03eb22da79c4690f9c9144bbf2b"
    private const val EXPECTED_SIZE = 67_770L
    private const val RECOVERY_IMAGE_PATH =
        "/content.info.apple.com/iPhone/061-6617.20090617.Ew3RP/x12222100_Recovery.ipsw"
    // Apple’s historical firmware CDN endpoint is HTTP-only; also try the current
    // Apple download hostname in case the legacy Akamai alias does not resolve.
    private val RECOVERY_IMAGE_URLS = listOf(
        "http://appldnld.apple.com.edgesuite.net" + RECOVERY_IMAGE_PATH,
        "http://appldnld.apple.com" + RECOVERY_IMAGE_PATH
    )

    fun imageFile(context: Context): File =
        File(File(context.filesDir, "recovery-firmware"), IMAGE_NAME)

    fun stage(context: Context): File {
        val target = imageFile(context)
        val directory = target.parentFile ?: error("Recovery firmware directory is unavailable")
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create Recovery firmware directory" }
        val temporary = File.createTempFile("n72-ibss-", ".tmp", directory)
        var connection: HttpURLConnection? = null
        try {
            var lastFailure: Throwable? = null
            for (candidate in RECOVERY_IMAGE_URLS) {
                try {
                    connection = (URL(candidate).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 15_000
                        readTimeout = 20_000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "Un1box/RecoveryFirmware")
                    }
                    val response = connection.responseCode
                    check(response == HttpURLConnection.HTTP_OK) {
                        "Apple Recovery firmware server returned HTTP $response"
                    }
                    break
                } catch (failure: Throwable) {
                    connection?.disconnect()
                    connection = null
                    lastFailure = failure
                }
            }
            check(connection != null) {
                "Could not resolve or connect to Apple's Recovery firmware servers. Check internet/DNS and retry. " + (lastFailure?.message.orEmpty())
            }
            val digest = MessageDigest.getInstance("SHA-1")
            var total = 0L
            connection.inputStream.use { input ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= EXPECTED_SIZE) { "Apple Recovery image is larger than the verified 7E18 image" }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            val sha1 = digest.digest().joinToString("") { "%02x".format(it) }
            check(total == EXPECTED_SIZE && sha1 == EXPECTED_SHA1) {
                "Downloaded Recovery iBSS is not the verified N72/7E18 image (size or SHA-1 mismatch)"
            }
            Os.rename(temporary.absolutePath, target.absolutePath)
            check(target.isFile && target.length() == EXPECTED_SIZE && sha1(target) == EXPECTED_SHA1) {
                "Published N72 Recovery iBSS failed verification"
            }
            return target
        } finally {
            connection?.disconnect()
            temporary.delete()
        }
    }

    fun requireAvailable(context: Context): File {
        val file = imageFile(context)
        check(file.isFile && file.length() == EXPECTED_SIZE) {
            "The verified N72/7E18 Recovery iBSS has not been retained yet. Connect to the internet and retry Recovery."
        }
        check(sha1(file) == EXPECTED_SHA1) {
            "The retained N72 Recovery iBSS failed its SHA-1 check; retry Recovery to download it again."
        }
        return file
    }

    private fun sha1(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
