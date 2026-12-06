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
        val log = File(context.filesDir, "service-logs/recovery-irecovery-${android.os.Process.myPid()}.log")
        log.parentFile?.mkdirs()

        // N72 Recovery now starts through direct-iboot with auto-boot=false in an
        // isolated NOR copy. Do not send iBSS/iBEC; wait for iBoot's Recovery USB mode.
        AppLog.i("N72 direct-iBoot Recovery: waiting for USB Recovery enumeration.")
        val output = awaitMode("Recovery", rpcSocket, 90, logQueries = true)
        runCatching { log.writeText(output + "\\n") }
        requireDeviceIdentity(output, "Recovery", "0x1281")
        AppLog.i("N72 Recovery confirmed by libirecovery: CPID 0x8720, iPod2,1, PID 0x1281.")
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
