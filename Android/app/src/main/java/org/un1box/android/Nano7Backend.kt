package org.un1box.android

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Optional Nano7 QEMU backend.
 *
 * This executable is deliberately kept separate from Native/LightTouch: it is a
 * standalone QEMU process built from NanoEmu, not an iOS guest engine and not a
 * RetailOS boot implementation. The APK contains it only when nano7QemuDir is
 * supplied to the Gradle build.
 */
internal object Nano7Backend {
    private const val PACKAGED_EXECUTABLE = "libnano7_qemu.so"

    fun isPackaged(context: Context): Boolean =
        File(context.applicationInfo.nativeLibraryDir, PACKAGED_EXECUTABLE).let {
            it.isFile && it.length() > 4096L && it.canExecute()
        }

    fun executable(context: Context): File {
        check(isPackaged(context)) {
            "Nano7 support is not included in this APK. Build with -Pnano7QemuDir=<ARM64 output directory>."
        }
        return AppNativeExecutable.stage(context, PACKAGED_EXECUTABLE, "nano7-qemu")
    }

    /** Lists display backends compiled into this exact Android executable. */
    fun displayBackends(context: Context, timeoutSeconds: Long = 10): String {
        require(timeoutSeconds in 1..30) { "Invalid Nano7 display probe timeout" }
        val process = ProcessBuilder(executable(context).absolutePath, "-display", "help")
            .redirectErrorStream(true)
            .start()
        val output = StringBuilder()
        val reader = Thread({
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    synchronized(output) {
                        if (output.length < 32 * 1024) output.append(line).append('\\n')
                    }
                }
            }
        }, "nano7-display-probe").apply { isDaemon = true; start() }
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            reader.join(1000)
            error("Nano7 QEMU display-backend probe timed out")
        }
        reader.join(1000)
        val result = synchronized(output) { output.toString() }
        check(process.exitValue() == 0) {
            "Nano7 QEMU display-backend probe failed (" + process.exitValue() + "): " + result
        }
        return result
    }

    /** Returns the registered machine list; this is a runtime smoke test, not a guest boot. */
    fun machineList(context: Context, timeoutSeconds: Long = 15): String {
        require(timeoutSeconds in 1..60) { "Invalid Nano7 probe timeout" }
        val process = ProcessBuilder(executable(context).absolutePath, "-machine", "help")
            .redirectErrorStream(true)
            .start()
        val output = StringBuilder()
        val reader = Thread({
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    synchronized(output) {
                        if (output.length < 64 * 1024) output.append(line).append('\n')
                    }
                }
            }
        }, "nano7-qemu-probe").apply { isDaemon = true; start() }
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            reader.join(1000)
            error("Nano7 QEMU machine-list probe timed out")
        }
        reader.join(1000)
        val result = synchronized(output) { output.toString() }
        check(process.exitValue() == 0) {
            "Nano7 QEMU machine-list probe failed (" + process.exitValue() + "): " + result
        }
        return result
    }
}
