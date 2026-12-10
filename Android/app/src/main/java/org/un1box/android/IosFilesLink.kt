package org.un1box.android

import android.content.Context
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedReader
import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.util.concurrent.TimeUnit

internal data class RemoteEntry(
    val name: String,
    val dir: Boolean?,
    val size: Long,
    val mtime: Long,
)

internal class FilesSession(context: Context, val socket: String) : Closeable {
    class Failure(message: String) : Exception(message)

    @Volatile var rootAccess: Boolean = false
        private set

    private val process: Process
    private val reader: BufferedReader
    private val writer: OutputStream
    @Volatile private var closed = false
    @Volatile private var responseDeadlineNanos = 0L
    @Volatile private var responseTimedOut = false
    @Volatile private var pendingOperation = "file service startup"

    init {
        val helper = File(context.applicationInfo.nativeLibraryDir, "liblt_appservice.so")
        if (!helper.canExecute()) throw Failure("File services are not included in this build.")
        process = ProcessBuilder(helper.absolutePath, "files-session", "--socket", socket)
            .redirectErrorStream(true).start()
        reader = process.inputStream.bufferedReader()
        writer = process.outputStream
        Thread({
            try {
                while (!closed && process.isAlive) {
                    Thread.sleep(200)
                    val deadline = responseDeadlineNanos
                    if (deadline != 0L && System.nanoTime() >= deadline) {
                        responseTimedOut = true
                        process.destroyForcibly()
                        break
                    }
                }
            } catch (_: InterruptedException) { }
        }, "ios-files-watchdog").apply { isDaemon = true; start() }

        beginResponseWait("file service startup", 30)
        val ready = try { read() } finally { endResponseWait() }
        if (!ready.optBoolean("ready")) throw Failure("The iOS file service did not become ready.")
        rootAccess = ready.optBoolean("root_access", false)
    }

    private fun beginResponseWait(operation: String, timeoutSeconds: Long) {
        responseTimedOut = false
        pendingOperation = operation
        responseDeadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
    }

    private fun endResponseWait() {
        responseDeadlineNanos = 0L
    }

    private fun read(): JSONObject {
        while (true) {
            val line = reader.readLine() ?: run {
                if (responseTimedOut) throw Failure("Timed out waiting for $pendingOperation. Check that the iOS device is running and connected, then try again.")
                throw Failure("The iOS file service stopped.")
            }
            if (line.isBlank()) continue
            val value = try { JSONObject(line) } catch (_: JSONException) { continue }
            if (value.has("error")) throw Failure(value.optString("error"))
            return value.optJSONObject("result") ?: continue
        }
    }

    @Synchronized
    private fun call(timeoutSeconds: Long, operation: String, vararg parts: String): JSONObject {
        require(parts.none { it.contains('\t') || it.contains('\n') || it.contains('\r') }) { "Invalid file name." }
        beginResponseWait(operation, timeoutSeconds)
        return try {
            writer.write((parts.joinToString("\t") + "\n").toByteArray(Charsets.UTF_8))
            writer.flush()
            read()
        } finally {
            endResponseWait()
        }
    }

    fun open(dir: String): List<RemoteEntry>? {
        val response = call(25, "listing folder $dir", "LIST", dir)
        if (!response.optBoolean("exists", true)) return null
        val entries = response.optJSONArray("entries") ?: return emptyList()
        return (0 until entries.length()).map { entries.getJSONObject(it) }.map {
            RemoteEntry(it.getString("name"), if (it.isNull("dir")) null else it.optBoolean("dir"),
                it.optLong("bytes"), it.optLong("mtime"))
        }
    }

    fun list(dir: String): List<RemoteEntry> = open(dir) ?: emptyList()

    fun mkdir(path: String) { call(30, "creating folder", "MKDIR", path) }
    fun remove(path: String) { call(30, "deleting item", "RM", path) }
    fun rename(from: String, to: String) { call(30, "renaming item", "RENAME", from, to) }
    fun pull(remote: String, to: File) { call(600, "downloading $remote", "PULL", remote, to.absolutePath) }
    fun push(from: File, remote: String) { call(600, "uploading $remote", "PUSH", from.absolutePath, remote) }

    val alive: Boolean get() = !closed && process.isAlive

    override fun close() {
        closed = true
        responseDeadlineNanos = 0L
        runCatching { writer.close() }
        if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
    }
}

internal object FilesLink {
    private val lock = Any()
    private var session: FilesSession? = null
    private var lastUse = 0L

    fun <T> use(context: Context, socket: String, block: (FilesSession) -> T): T = synchronized(lock) {
        var current = session
        if (current == null || current.socket != socket || !current.alive) {
            runCatching { current?.close() }
            current = FilesSession(context.applicationContext, socket)
            session = current
        }
        try {
            block(current)
        } catch (e: FilesSession.Failure) {
            if (!current.alive) {
                runCatching { current.close() }
                session = null
            }
            throw e
        } finally {
            lastUse = System.nanoTime()
        }
    }

    fun closeIfIdle(seconds: Long) {
        synchronized(lock) {
            val open = session ?: return
            if (seconds == 0L || TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - lastUse) >= seconds || !open.alive) {
                runCatching { open.close() }
                session = null
            }
        }
    }
}
