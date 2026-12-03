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
    @Volatile private var lastActivity = System.nanoTime()
    @Volatile private var closed = false
    @Volatile private var idleLimit = 40L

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
                    Thread.sleep(1000)
                    if (TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - lastActivity) > idleLimit) {
                        process.destroyForcibly()
                        break
                    }
                }
            } catch (_: InterruptedException) { }
        }, "ios-files-watchdog").apply { isDaemon = true; start() }
        val ready = read()
        if (!ready.optBoolean("ready")) throw Failure("The iOS file service did not become ready.")
        rootAccess = ready.optBoolean("root_access", false)
        idleLimit = 600L
    }

    private fun read(): JSONObject {
        while (true) {
            val line = reader.readLine() ?: throw Failure("The iOS file service stopped.")
            lastActivity = System.nanoTime()
            if (line.isBlank()) continue
            val value = try { JSONObject(line) } catch (_: JSONException) { continue }
            if (value.has("error")) throw Failure(value.optString("error"))
            return value.optJSONObject("result") ?: continue
        }
    }

    @Synchronized
    private fun call(vararg parts: String): JSONObject {
        require(parts.none { it.contains('\t') || it.contains('\n') || it.contains('\r') }) { "Invalid file name." }
        writer.write((parts.joinToString("\t") + "\n").toByteArray(Charsets.UTF_8))
        writer.flush()
        lastActivity = System.nanoTime()
        return read()
    }

    fun open(dir: String): List<RemoteEntry>? {
        val response = call("LIST", dir)
        if (!response.optBoolean("exists", true)) return null
        val entries = response.optJSONArray("entries") ?: return emptyList()
        return (0 until entries.length()).map { entries.getJSONObject(it) }.map {
            RemoteEntry(it.getString("name"), if (it.isNull("dir")) null else it.optBoolean("dir"),
                it.optLong("bytes"), it.optLong("mtime"))
        }
    }

    fun list(dir: String): List<RemoteEntry> = open(dir) ?: emptyList()

    fun mkdir(path: String) { call("MKDIR", path) }
    fun remove(path: String) { call("RM", path) }
    fun rename(from: String, to: String) { call("RENAME", from, to) }
    fun pull(remote: String, to: File) { call("PULL", remote, to.absolutePath) }
    fun push(from: File, remote: String) { call("PUSH", from.absolutePath, remote) }

    val alive: Boolean get() = !closed && process.isAlive

    override fun close() {
        closed = true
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
