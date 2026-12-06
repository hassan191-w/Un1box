package org.un1box.android

import android.content.Context
import java.util.concurrent.TimeUnit

/** Uses the pinned libirecovery implementation through JNI; no helper process or physical USB fallback. */
internal object RecoveryIbsSUpload {
    private const val QUERY_TIMEOUT_SECONDS = 4L
    private const val UPLOAD_TIMEOUT_SECONDS = 90L

    init {
        System.loadLibrary("libirecovery_jni")
    }

    fun enterRecovery(context: Context, rpcSocket: String) {
        require(rpcSocket.isNotBlank()) { "The private Recovery RPC socket is unavailable." }
        val ibss = N72RecoveryFirmware.requireAvailable(context)
        val before = awaitMode("DFU", 30)
        requireDeviceIdentity(before, "DFU", "0x1227")

        val uploadResult = runCatching { nativeUpload(ibss.absolutePath) }
            .getOrElse { failure ->
                throw IllegalStateException("The in-process iBSS uploader failed: ${failure.message}", failure)
            }
        check(uploadResult == 0) {
            "The verified 7E18 iBSS upload failed (libirecovery error $uploadResult)."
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
