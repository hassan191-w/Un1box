package org.un1box.android

import android.content.Context
import android.os.Process
import android.system.Os
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Owns the emulator-only Recovery RPC/TCPUSB bridge for one DFU or Recovery worker. */
internal class RecoveryBridge(private val context: Context) {
    private val binary get() = File(context.applicationInfo.nativeLibraryDir, "libusb_recovery_bridge.so")
    private val runRoot get() = File(context.filesDir, "recovery-run")
    private val logs get() = File(context.filesDir, "service-logs")
    private var child: java.lang.Process? = null
    private var previousUsbEndpoint: String? = null
    @Volatile var rpcSocket: String? = null
        private set
    @Volatile var tcpEndpoint: String? = null
        private set

    fun start(qemuSocket: String): String? {
        stop()
        if (!binary.canExecute())
            return "Recovery transport is not included in this build."
        if (qemuSocket.isBlank())
            return "The existing usbmuxd QEMU socket is unavailable."

        val directory = File(runRoot, Process.myPid().toString())
        val rpc = File(directory, "irecovery.sock")
        val log = File(logs, "recovery-${Process.myPid()}.log")
        try {
            for (dir in listOf(runRoot, directory, logs)) {
                dir.mkdirs()
                Os.chmod(dir.absolutePath, 0x1c0) // 0700
            }
            rpc.delete()
            log.delete()
            val builder = ProcessBuilder(
                binary.absolutePath,
                "--socket", rpc.absolutePath,
                "--port", "0",
                "--usbmuxd", qemuSocket
            ).redirectErrorStream(true)
            builder.environment().apply {
                put("LT_PARENT_DEATH_SIGNAL", "1")
                put("LT_PARENT_PID", Process.myPid().toString())
            }
            val process = builder.start()
            child = process
            val reader = process.inputStream.bufferedReader(Charsets.UTF_8)
            var ready: String? = null
            val startupLines = ArrayList<String>()
            while (process.isAlive && ready == null) {
                val line = reader.readLine() ?: break
                startupLines += line
                if (line.startsWith("READY ")) ready = line
            }
            startupLines.forEach { appendLog(log, it) }
            if (ready == null || !process.isAlive) {
                stop()
                return "Recovery bridge failed to become ready. See service-logs/recovery-${Process.myPid()}.log."
            }
            val endpoint = Regex("""tcp=127\.0\.0\.1:(\d+)""")
                .find(ready)?.groupValues?.getOrNull(1)?.let { "127.0.0.1:$it" }
            val rpcReported = Regex("""rpc=([^ ]+)""").find(ready)?.groupValues?.getOrNull(1)
            if (endpoint == null || rpcReported != rpc.absolutePath) {
                stop()
                return "Recovery bridge reported an invalid listener configuration."
            }

            previousUsbEndpoint = qemuSocket
            rpcSocket = rpc.absolutePath
            tcpEndpoint = endpoint
            Os.setenv("IRECV_QEMU_SOCKET", rpc.absolutePath, true)
            Os.setenv("IT_USB_TCP", endpoint, true)

            Thread({
                try {
                    reader.useLines { lines -> lines.forEach { appendLog(log, it) } }
                } catch (_: IOException) {
                }
            }, "recovery-bridge-log").apply {
                isDaemon = true
                start()
            }
            return null
        } catch (failure: Throwable) {
            stop()
            return "Could not start Recovery transport: ${failure.message ?: failure.javaClass.simpleName}"
        }
    }

    private fun appendLog(file: File, line: String) {
        runCatching {
            FileOutputStream(file, true).bufferedWriter(Charsets.UTF_8).use {
                it.appendLine(line)
            }
            Os.chmod(file.absolutePath, 0x180) // 0600
        }
    }

    fun stop() {
        rpcSocket = null
        tcpEndpoint = null
        runCatching { Os.unsetenv("IRECV_QEMU_SOCKET") }
        previousUsbEndpoint?.let { endpoint ->
            runCatching { Os.setenv("IT_USB_TCP", endpoint, true) }
        }
        previousUsbEndpoint = null
        child?.let { process ->
            runCatching {
                process.destroy()
                if (!process.waitFor(2, TimeUnit.SECONDS))
                    process.destroyForcibly()
            }
        }
        child = null
    }
}
