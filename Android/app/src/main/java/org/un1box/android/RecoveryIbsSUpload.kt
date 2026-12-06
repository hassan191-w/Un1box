package org.un1box.android

import android.content.Context
import java.io.File

/** Queries and uploads through the same in-process libirecovery QEMU transport. */
internal object RecoveryIbsSUpload {
    init {
        System.loadLibrary("irecovery_jni")
    }

    fun enterRecovery(context: Context, rpcSocket: String, preparedBase: File) {
        require(rpcSocket.isNotBlank()) { "The private Recovery RPC socket is unavailable." }
        val ibss = N72RecoveryFirmware.requireAvailable(preparedBase)
        val before = awaitMode("DFU", rpcSocket, 30)
        requireDeviceIdentity(before, "DFU", "0x1227")

        val log = File(context.filesDir, "service-logs/recovery-irecovery-${android.os.Process.myPid()}.log")
        log.parentFile?.mkdirs()
        AppLog.i("N72 iBSS upload: opening the in-process libirecovery transport.")
        val result = runCatching { nativeSendFile(ibss.absolutePath, rpcSocket) }
            .getOrElse { failure -> "ERROR: native iBSS upload threw ${failure.javaClass.simpleName}: ${failure.message}" }
        runCatching { log.writeText(result + "\n") }
        check(result.startsWith("OK:")) {
            "In-process libirecovery iBSS upload failed. See ${log.absolutePath}.\n$result"
        }

        AppLog.i("N72 iBSS upload: $result")
        val after = awaitMode("Recovery", rpcSocket, 45, logQueries = true)
        AppLog.i("N72 post-upload USB query (final): $after")
        requireDeviceIdentity(after, "Recovery", "0x1281")
        AppLog.i("N72 7E18 iBSS uploaded; in-process libirecovery confirmed CPID 0x8720, iPod2,1, Recovery mode.")

        // iBSS is now running and has re-enumerated as Recovery. Upload the original
        // signed iBEC IMG3 without the DFU finish notification, then ask iBSS to execute it.
        val ibec = N72RecoveryFirmware.requireIbecAvailable(preparedBase)
        val ibecResult = runCatching { nativeSendIbecAndGo(ibec.absolutePath, rpcSocket) }
            .getOrElse { failure -> "ERROR: native iBEC upload threw ${failure.javaClass.simpleName}: ${failure.message}" }
        runCatching { log.appendText(ibecResult + "\n") }
        check(ibecResult.startsWith("OK:")) {
            "In-process libirecovery iBEC upload/execute failed. See ${log.absolutePath}.\n$ibecResult"
        }
        AppLog.i("N72 iBEC upload and go command: $ibecResult")

        // iBEC may briefly disconnect while taking over; reconnect to its Recovery prompt
        // before sending the board-matched cable/iTunes picture and asking it to display it.
        val afterIbec = awaitMode("Recovery", rpcSocket, 45, logQueries = true)
        requireDeviceIdentity(afterIbec, "Recovery", "0x1281")
        val picture = N72RecoveryFirmware.requireRecoveryPicture(preparedBase)
        val pictureResult = runCatching { nativeSendRecoveryPicture(picture.absolutePath, rpcSocket) }
            .getOrElse { failure -> "ERROR: native Recovery picture upload threw ${failure.javaClass.simpleName}: ${failure.message}" }
        runCatching { log.appendText(pictureResult + "\n") }
        check(pictureResult.startsWith("OK:")) {
            "In-process libirecovery Recovery picture upload/display failed. See ${log.absolutePath}.\n$pictureResult"
        }
        AppLog.i("N72 Recovery cable/iTunes picture upload and setpicture: $pictureResult")
    }

    private fun awaitMode(mode: String, rpcSocket: String, seconds: Int, logQueries: Boolean = false): String {
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(seconds.toLong())
        var last = ""
        var lastLogged = ""
        while (System.nanoTime() < deadline) {
            last = nativeQueryWithSocket(rpcSocket)
            if (logQueries && last != lastLogged) {
                AppLog.i("N72 USB query while waiting for $mode: $last")
                lastLogged = last
            }
            if (!last.startsWith("ERROR:") && last.contains("MODE: $mode")) return last
            Thread.sleep(250)
        }
        throw IllegalStateException(
            "Timed out waiting for N72 $mode enumeration. Last libirecovery query: ${last.takeLast(1200)}"
        )
    }

    private fun requireDeviceIdentity(output: String, expectedMode: String, expectedPid: String) {
        check(output.contains("CPID: 0x8720", ignoreCase = true)) {
            "Unexpected chip identity while expecting N72 $expectedMode: ${output.takeLast(1200)}"
        }
        check(output.contains("PRODUCT: iPod2,1")) {
            "Unexpected product identity while expecting N72 $expectedMode: ${output.takeLast(1200)}"
        }
        check(output.contains("PID: $expectedPid", ignoreCase = true)) {
            "Expected USB PID $expectedPid while expecting N72 $expectedMode: ${output.takeLast(1200)}"
        }
        check(output.contains("MODE: $expectedMode")) {
            "Expected $expectedMode but libirecovery reported: ${output.takeLast(1200)}"
        }
    }

    fun queryDevice(rpcSocket: String): String {
        require(rpcSocket.isNotBlank()) { "The Recovery RPC socket is unavailable." }
        return nativeQueryWithSocket(rpcSocket)
    }

    fun runRecoveryCommand(command: String, rpcSocket: String): String {
        require(command.isNotBlank() && command.length <= 512 && '\n' !in command && '\r' !in command) {
            "Enter one iBoot command (up to 512 characters)."
        }
        require(rpcSocket.isNotBlank()) { "The Recovery RPC socket is unavailable." }
        return nativeSendRecoveryCommand(command, rpcSocket)
    }

    fun sendCustomRecoveryFile(filePath: String, rpcSocket: String): String {
        val file = File(filePath)
        require(file.isFile && file.extension.lowercase() in setOf("img3", "bin")) {
            "Choose an existing .img3 or .bin file."
        }
        require(rpcSocket.isNotBlank()) { "The Recovery RPC socket is unavailable." }
        return nativeSendCustomFile(file.absolutePath, rpcSocket)
    }

    private external fun nativeQuery(): String
    private external fun nativeQueryWithSocket(rpcSocket: String): String
    private external fun nativeSendRecoveryCommand(command: String, rpcSocket: String): String
    private external fun nativeSendCustomFile(path: String, rpcSocket: String): String
    private external fun nativeSendFile(path: String, rpcSocket: String): String
    private external fun nativeSendIbecAndGo(path: String, rpcSocket: String): String
    private external fun nativeSendRecoveryPicture(path: String, rpcSocket: String): String
}
