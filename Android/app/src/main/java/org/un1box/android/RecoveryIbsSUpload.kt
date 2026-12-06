package org.un1box.android

import android.content.Context
import java.util.concurrent.TimeUnit
import java.io.File

/** Queries through JNI and uploads through the pinned upstream irecovery CLI over the private QEMU-only socket. */
internal object RecoveryIbsSUpload {
    private const val QUERY_TIMEOUT_SECONDS = 4L
    private const val UPLOAD_TIMEOUT_SECONDS = 90L

    init {
        System.loadLibrary("irecovery_jni")
    }

    fun enterRecovery(context: Context, rpcSocket: String) {
        require(rpcSocket.isNotBlank()) { "The private Recovery RPC socket is unavailable." }
        val ibss = N72RecoveryFirmware.requireAvailable(context)
        val before = awaitMode("DFU", 30)
        requireDeviceIdentity(before, "DFU", "0x1227")

        // Follow the proven qemu-ios host path: the upstream irecovery CLI
        // uses IRECV_SEND_OPT_DFU_NOTIFY_FINISH for -f, including DFU completion.
        // The former JNI shortcut passed IRECV_SEND_OPT_NONE instead.
        val binary = File(context.applicationInfo.nativeLibraryDir, "libirecovery_qemu.so")
        check(binary.isFile && binary.canExecute()) {
            "The bundled irecovery executable is missing or not executable: ${binary.absolutePath}"
        }
        val log = File(context.filesDir, "service-logs/recovery-irecovery-${android.os.Process.myPid()}.log")
        log.parentFile?.mkdirs()
        val process = ProcessBuilder(binary.absolutePath, "-v", "-f", ibss.absolutePath).apply {
            redirectErrorStream(true)
            redirectOutput(log)
            environment()["IRECV_QEMU_SOCKET"] = rpcSocket
        }.start()
        val finished = process.waitFor(UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        if (!finished) {
            process.destroy()
            if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
            throw IllegalStateException("Upstream irecovery timed out during iBSS upload. See ${log.absolutePath}")
        }
        val uploadResult = process.exitValue()
        check(uploadResult == 0) {
            val detail = runCatching { log.readText().takeLast(6000) }.getOrDefault("No irecovery log was produced.")
            "Upstream irecovery -f failed with exit code $uploadResult. See ${log.absolutePath}.\n$detail"
        }

        val after = awaitMode("Recovery", 35)
        requireDeviceIdentity(after, "Recovery", "0x1281")
        AppLog.i("N72 7E18 iBSS uploaded; in-process libirecovery confirmed CPID 0x8720, iPod2,1, Recovery mode.")
    }

    private fun awaitMode(mode: String, seconds: Int): String {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds.toLong())
        var last = ""
        while (System.nanoTime() < deadline) {
            last = nativeQuery()
            if (last.startsWith("ERROR:").not() && last.contains("MODE: $mode")) return last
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

    private external fun nativeQuery(): String
    private external fun nativeUpload(path: String): Int
}
