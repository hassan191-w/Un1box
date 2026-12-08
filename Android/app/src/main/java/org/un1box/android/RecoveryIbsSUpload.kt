package org.un1box.android

import android.content.Context
import java.io.File

/** Queries and uploads through the same in-process libirecovery QEMU transport. */
internal object RecoveryIbsSUpload {
    init {
        System.loadLibrary("irecovery_jni")
    }

    fun enterRecovery(
        context: Context,
        rpcSocket: String,
        preparedBase: File,
        expectedCpid: String = "0x8720",
        expectedProduct: String = "iPod2,1",
    ) {
        require(rpcSocket.isNotBlank()) { "The private Recovery RPC socket is unavailable." }
        val log = File(context.filesDir, "service-logs/recovery-irecovery-${android.os.Process.myPid()}.log")
        log.parentFile?.mkdirs()

        // N72 and K48 Recovery start through their prepared iBoot/NOR paths. Do not
        // upload iBSS/iBEC here; verify that iBoot actually enumerates in Recovery.
        AppLog.i("$expectedProduct iBoot Recovery: waiting for USB Recovery enumeration.")
        val output = awaitMode("Recovery", rpcSocket, 90, logQueries = true)
        runCatching { log.writeText(output + "\n") }
        requireDeviceIdentity(output, "Recovery", "0x1281", expectedCpid, expectedProduct)
        AppLog.i("$expectedProduct Recovery confirmed by libirecovery: CPID $expectedCpid, PID 0x1281.")
    }

    private fun awaitMode(mode: String, rpcSocket: String, seconds: Int, logQueries: Boolean = false): String {
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(seconds.toLong())
        var last = ""
        var lastLogged = ""
        while (System.nanoTime() < deadline) {
            last = nativeQueryWithSocket(rpcSocket)
            if (logQueries && last != lastLogged) {
                AppLog.i("USB query while waiting for $mode: $last")
                lastLogged = last
            }
            if (!last.startsWith("ERROR:") && last.contains("MODE: $mode")) return last
            Thread.sleep(250)
        }
        throw IllegalStateException(
            "Timed out waiting for $mode enumeration. Last libirecovery query: ${last.takeLast(1200)}"
        )
    }

    private fun requireDeviceIdentity(
        output: String,
        expectedMode: String,
        expectedPid: String,
        expectedCpid: String,
        expectedProduct: String,
    ) {
        check(output.contains("CPID: $expectedCpid", ignoreCase = true)) {
            "Unexpected chip identity while expecting $expectedProduct $expectedMode: ${output.takeLast(1200)}"
        }
        check(output.contains("PRODUCT: $expectedProduct")) {
            "Unexpected product identity while expecting $expectedProduct $expectedMode: ${output.takeLast(1200)}"
        }
        check(output.contains("PID: $expectedPid", ignoreCase = true)) {
            "Expected USB PID $expectedPid while expecting $expectedProduct $expectedMode: ${output.takeLast(1200)}"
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
