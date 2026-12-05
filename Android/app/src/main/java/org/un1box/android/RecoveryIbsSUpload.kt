package org.un1box.android

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/** Runs stock libirecovery over the private QEMU RPC socket; never falls back to physical USB. */
internal object RecoveryIbsSUpload {
    private const val QUERY_TIMEOUT_SECONDS = 4L
    private const val UPLOAD_TIMEOUT_SECONDS = 90L

    fun enterRecovery(context: Context, rpcSocket: String) {
        require(rpcSocket.isNotBlank()) { "The private Recovery RPC socket is unavailable." }
        val binary = File(context.applicationInfo.nativeLibraryDir, "libirecovery_qemu.so")
        check(binary.canExecute()) { "This build does not include the Android libirecovery uploader." }

        val ipsw = File(IpswDownload.directory(context), "iPod2,1_3.1.3_7E18_Restore.ipsw")
        check(ipsw.isFile) { "The verified iOS 3.1.3 (7E18) IPSW is not available in this app's firmware folder." }

        val extracted = N72IbsSExtractor.extract(ipsw, File(context.cacheDir, "recovery-ibss"))
        try {
            val before = awaitMode(binary, rpcSocket, "DFU", 30)
            requireDeviceIdentity(before, "DFU", "0x1227")
            val upload = run(binary, rpcSocket, listOf("-f", extracted.file.absolutePath), UPLOAD_TIMEOUT_SECONDS)
            check(upload.exitCode == 0) {
                "The 7E18 iBSS upload failed (irecovery exit ${upload.exitCode}): ${upload.output.takeLast(1800)}"
            }
            val after = awaitMode(binary, rpcSocket, "Recovery", 35)
            requireDeviceIdentity(after, "Recovery", "0x1281")
            AppLog.i("N72 7E18 iBSS uploaded; libirecovery confirmed CPID 0x8720, iPod2,1, Recovery mode.")
        } finally {
            extracted.file.delete()
        }
    }

    private fun awaitMode(binary: File, socket: String, mode: String, seconds: Int): String {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds.toLong())
        var last = ""
        while (System.nanoTime() < deadline) {
            val result = run(binary, socket, listOf("-q"), QUERY_TIMEOUT_SECONDS)
            last = result.output
            if (result.exitCode == 0 && last.contains("MODE: $mode")) return last
            Thread.sleep(250)
        }
        throw IllegalStateException("Timed out waiting for N72 $mode enumeration. Last irecovery output: ${last.takeLast(1200)}")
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

    private data class Result(val exitCode: Int, val output: String)

    private fun run(binary: File, socket: String, args: List<String>, timeoutSeconds: Long): Result {
        val process = ProcessBuilder(listOf(binary.absolutePath) + args)
            .redirectErrorStream(true)
            .apply { environment()["IRECV_QEMU_SOCKET"] = socket }
            .start()
        val output = ByteArrayOutputStream()
        val reader = Thread({
            process.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    synchronized(output) {
                        if (output.size() < 1024 * 1024)
                            output.write(buffer, 0, minOf(count, 1024 * 1024 - output.size()))
                    }
                }
            }
        }, "irecovery-output").apply { isDaemon = true; start() }
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroy()
            if (!process.waitFor(1, TimeUnit.SECONDS)) process.destroyForcibly()
            reader.join(1000)
            throw IllegalStateException("libirecovery timed out during ${args.firstOrNull() ?: "query"}")
        }
        reader.join(1500)
        val text = synchronized(output) { output.toString(Charsets.UTF_8.name()) }
        return Result(process.exitValue(), text)
    }
}
