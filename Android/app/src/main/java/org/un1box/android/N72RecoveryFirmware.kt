package org.un1box.android

import android.content.Context
import android.system.Os
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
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
        "/iPhone/061-6617.20090617.Ew3RP/x12222100_Recovery.ipsw"
    // Use Apple's current secure download hostname; the legacy edgesuite alias
    // no longer resolves reliably on Android networks.
    private val RECOVERY_IMAGE_URLS = listOf(
        "https://secure-appldnld.apple.com" + RECOVERY_IMAGE_PATH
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
            logFirstBytes(temporary, "downloaded")
            if (isZip(temporary)) {
                AppLog.i("[recovery-firmware] Download is ZIP; extracting verified IMG3 entry.")
                extractImg3FromZip(temporary, target)
            } else {
                Os.rename(temporary.absolutePath, target.absolutePath)
                check(target.isFile && target.length() == EXPECTED_SIZE && sha1(target) == EXPECTED_SHA1) {
                    "Published N72 Recovery iBSS failed verification"
                }
            }
            logFirstBytes(target, "staged")
            return target
        } finally {
            connection?.disconnect()
            temporary.delete()
        }
    }

    fun requireAvailable(context: Context): File {
        val file = imageFile(context)
        check(file.isFile) {
            "The verified N72/7E18 Recovery iBSS has not been retained yet. Connect to the internet and retry Recovery."
        }
        logFirstBytes(file, "retained")
        if (isZip(file)) {
            check(file.length() == EXPECTED_SIZE && sha1(file) == EXPECTED_SHA1) {
                "The retained N72 Recovery ZIP failed its size or SHA-1 check; retry Recovery to download it again."
            }
            AppLog.i("[recovery-firmware] Retained file is the verified ZIP; extracting IMG3 in place.")
            extractImg3FromZip(file, file)
        } else if (file.length() == EXPECTED_SIZE) {
            check(sha1(file) == EXPECTED_SHA1) {
                "The retained N72 Recovery iBSS failed its SHA-1 check; retry Recovery to download it again."
            }
        }
        check(file.length() >= 4 && hasImg3Header(file)) {
            "The retained N72 Recovery file is neither the verified ZIP nor an IMG3 image."
        }
        logFirstBytes(file, "ready")
        logImg3Structure(file)
        return file
    }

    private fun logFirstBytes(file: File, label: String) {
        val bytes = ByteArray(16)
        val count = FileInputStream(file).use { it.read(bytes) }.coerceAtLeast(0)
        val hex = bytes.take(count).joinToString(" ") { "%02X".format(it) }
        AppLog.i("[recovery-firmware] $label first ${count} bytes (hex): $hex")
    }

    private fun isZip(file: File): Boolean {
        if (file.length() < 4) return false
        val signature = ByteArray(4)
        FileInputStream(file).use { input -> if (input.read(signature) != 4) return false }
        return signature.contentEquals(byteArrayOf(0x50, 0x4b, 0x03, 0x04))
    }

    private fun hasImg3Header(file: File): Boolean {
        if (file.length() < 4) return false
        val header = ByteArray(4)
        FileInputStream(file).use { input -> if (input.read(header) != 4) return false }
        return header.contentEquals(byteArrayOf(0x49, 0x6d, 0x67, 0x33))
    }

    private fun extractImg3FromZip(archive: File, destination: File) {
        val outputTemp = File.createTempFile("n72-img3-", ".tmp", destination.parentFile)
        var found = false
        try {
            ZipInputStream(FileInputStream(archive)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    AppLog.i("[recovery-firmware] ZIP entry: ${entry.name}")
                    if (!entry.isDirectory && !found) {
                        val candidate = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val count = zip.read(buffer)
                            if (count < 0) break
                            total += count
                            check(total <= 16 * 1024 * 1024) {
                                "ZIP entry is too large to be a valid N72 iBSS image"
                            }
                            candidate.write(buffer, 0, count)
                        }
                        val bytes = candidate.toByteArray()
                        if (bytes.size >= 4 && bytes.copyOfRange(0, 4)
                                .contentEquals(byteArrayOf(0x49, 0x6d, 0x67, 0x33))) {
                            FileOutputStream(outputTemp).use { output ->
                                output.write(bytes)
                                output.fd.sync()
                            }
                            found = true
                            AppLog.i("[recovery-firmware] Selected IMG3 entry: ${entry.name}, bytes=${bytes.size}")
                        }
                    }
                    zip.closeEntry()
                }
            }
            check(found) { "Verified Recovery ZIP contains no entry beginning with the IMG3 header" }
            Os.rename(outputTemp.absolutePath, destination.absolutePath)
            check(hasImg3Header(destination)) { "Extracted N72 iBSS failed IMG3 header verification" }
        } finally {
            outputTemp.delete()
        }
    }

    /**
     * Record IMG3 structure without changing the Apple-supplied bytes. KBAG presence is a useful
     * encryption diagnostic, but is not by itself proof that SecureROM rejected the image.
     */
    private fun logImg3Structure(file: File) {
        try {
            val bytes = file.readBytes()
            if (bytes.size < 0x14 || !bytes.copyOfRange(0, 4).contentEquals(byteArrayOf(0x49, 0x6d, 0x67, 0x33))) {
                AppLog.w("[recovery-firmware] Verified N72 image does not have an IMG3 header.")
                return
            }
            fun u32(offset: Int): Long =
                (bytes[offset].toLong() and 0xff) or
                    ((bytes[offset + 1].toLong() and 0xff) shl 8) or
                    ((bytes[offset + 2].toLong() and 0xff) shl 16) or
                    ((bytes[offset + 3].toLong() and 0xff) shl 24)
            val declared = u32(4).coerceAtMost(bytes.size.toLong()).toInt()
            val tags = mutableListOf<String>()
            var dataLength = -1L
            var hasKbag = false
            var offset = 0x14
            while (offset + 12 <= declared) {
                val tag = String(bytes, offset, 4, Charsets.US_ASCII).reversed()
                val total = u32(offset + 4)
                val length = u32(offset + 8)
                if (total < 12 || total > (declared - offset).toLong() || length > total - 12) break
                tags += tag
                if (tag == "KBAG") hasKbag = true
                if (tag == "DATA") dataLength = length
                offset += total.toInt()
            }
            AppLog.i("[recovery-firmware] IMG3 bytes=${bytes.size}, tags=${tags.joinToString(",")}, " +
                "KBAG=${if (hasKbag) "present" else "absent"}, DATA=${dataLength} bytes. " +
                "This retained Recovery image is stored byte-for-byte from Apple's download; FirmwareKit decrypt/patch is not applied.")
        } catch (failure: Throwable) {
            AppLog.w("[recovery-firmware] Could not inspect IMG3 tags: ${failure.message}")
        }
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
