package org.un1box.android

import android.content.Context
import android.os.Process
import android.system.Os
import java.io.File
import java.io.FileOutputStream
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

/** Runs the emulator-only Recovery transport inside the app's existing JNI process. */
internal class RecoveryBridge(private val context: Context) {
    private val runRoot get() = File(context.filesDir, "recovery-run")
    private val logs get() = File(context.filesDir, "service-logs")
    @Volatile private var worker: Thread? = null
    @Volatile private var workerResult: Int? = null
    private var previousUsbEndpoint: String? = null
    @Volatile var rpcSocket: String? = null
        private set
    @Volatile var tcpEndpoint: String? = null
        private set

    @Synchronized
    fun start(qemuSocket: String): String? {
        stop()
        if (worker?.isAlive == true) return "The previous in-process Recovery transport is still shutting down; retry after it exits."
        if (qemuSocket.isBlank()) return "The existing usbmuxd QEMU socket is unavailable."
        val directory = File(runRoot, Process.myPid().toString())
        val rpc = File(directory, "irecovery.sock")
        val log = File(logs, "recovery-${Process.myPid()}.log")
        val port = try { ServerSocket(0).use { it.localPort } } catch (failure: Throwable) {
            return "Could not reserve the local Recovery TCPUSB port: ${failure.message}"
        }
        try {
            for (dir in listOf(runRoot, directory, logs)) {
                dir.mkdirs()
                Os.chmod(dir.absolutePath, 0x1c0)
            }
            rpc.delete()
            log.delete()
            workerResult = null
            val thread = Thread({
                val result = runCatching { nativeRun(rpc.absolutePath, qemuSocket, port) }
                    .getOrElse { failure ->
                        appendLog(log, "JNI Recovery bridge failed: ${failure.message ?: failure.javaClass.simpleName}")
                        -1
                    }
                workerResult = result
            }, "recovery-bridge-jni")
            worker = thread
            thread.isDaemon = true
            thread.start()

            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (System.nanoTime() < deadline && thread.isAlive && !rpc.exists()) Thread.sleep(25)
            if (!rpc.exists() || !thread.isAlive) {
                val result = workerResult
                stop()
                return "In-process Recovery bridge did not create its RPC socket (result ${result ?: "still starting"}). See service-logs/recovery-${Process.myPid()}.log."
            }
            previousUsbEndpoint = qemuSocket
            rpcSocket = rpc.absolutePath
            tcpEndpoint = "127.0.0.1:$port"
            Os.setenv("IRECV_QEMU_SOCKET", rpc.absolutePath, true)
            Os.setenv("IT_USB_TCP", "127.0.0.1:$port", true)
            return null
        } catch (failure: Throwable) {
            stop()
            return "Could not start in-process Recovery transport: ${failure.message ?: failure.javaClass.simpleName}"
        }
    }

    private fun appendLog(file: File, line: String) {
        runCatching {
            FileOutputStream(file, true).bufferedWriter(Charsets.UTF_8).use { it.appendLine(line) }
            Os.chmod(file.absolutePath, 0x180)
        }
    }

    @Synchronized
    fun stop() {
        rpcSocket = null
        tcpEndpoint = null
        runCatching { Os.unsetenv("IRECV_QEMU_SOCKET") }
        previousUsbEndpoint?.let { endpoint -> runCatching { Os.setenv("IT_USB_TCP", endpoint, true) } }
        previousUsbEndpoint = null
        val thread = worker
        if (thread != null) {
            runCatching { nativeStop() }
            runCatching { thread.join(3000) }
            if (!thread.isAlive) worker = null
        }
    }

    private external fun nativeRun(rpcPath: String, handoffPath: String, port: Int): Int
    private external fun nativeStop()

    companion object {
        init { System.loadLibrary("un1box_jni") }
    }
}
