package org.un1box.android

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import android.webkit.MimeTypeMap
import java.io.File
import java.util.concurrent.Executors

class IosFilesActivity : ComponentActivity() {
    companion object { const val EXTRA_SOCKET = "org.un1box.android.extra.IOS_FILES_SOCKET" }

    private val io = Executors.newSingleThreadExecutor()
    private var socket by mutableStateOf("")
    private var path by mutableStateOf("/")
    private var entries by mutableStateOf(emptyList<RemoteEntry>())
    private var status by mutableStateOf("Connecting to the iOS device…")
    private var busy by mutableStateOf(false)
    private var rootAccess by mutableStateOf(false)
    private var query by mutableStateOf("")
    private var sortMode by mutableStateOf(0)
    private val selected = mutableStateListOf<String>()
    private var folderDialog by mutableStateOf(false)
    private var folderName by mutableStateOf("")
    private var deleteDialog by mutableStateOf(false)
    private var renameDialog by mutableStateOf(false)
    private var renameName by mutableStateOf("")
    private var renameOriginal by mutableStateOf("")

    private val uploadPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) upload(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        socket = intent.getStringExtra(EXTRA_SOCKET).orEmpty()
        if (socket.isEmpty()) {
            status = "No active iOS device. Start the device, then open Files again."
        } else {
            refresh("/")
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF79B8FF),
                secondary = Color(0xFF8BD5CA),
                background = Color(0xFF0B1018),
                surface = Color(0xFF151E2B),
                surfaceVariant = Color(0xFF202C3B),
            )) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    BackHandler(enabled = path != "/" || selected.isNotEmpty()) {
                        if (selected.isNotEmpty()) selected.clear() else up()
                    }
                    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text("Apple device files", style = MaterialTheme.typography.headlineSmall)
                                Text(if (rootAccess) "Full filesystem · read-only" else "Media folder · AFC", style = MaterialTheme.typography.labelMedium,
                                    color = Color(0xFF8BD5CA))
                            }
                            TextButton(onClick = { refresh(path) }, enabled = !busy) { Text("Refresh") }
                            TextButton(onClick = { finish() }) { Text("Close") }
                        }
                        Spacer(Modifier.height(10.dp))
                        Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text("LOCATION", style = MaterialTheme.typography.labelSmall, color = Color(0xFF8BD5CA))
                                Text(path, style = MaterialTheme.typography.bodyMedium)
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = query, onValueChange = { query = it },
                                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                                    placeholder = { Text("Search this folder") },
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!rootAccess) {
                                Button(onClick = { uploadPicker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Upload") }
                                OutlinedButton(onClick = { folderName = ""; folderDialog = true }, enabled = !busy) { Text("New folder") }
                            } else {
                                Button(onClick = { exportIosRoot() }, enabled = !busy) { Text("Export iOS root") }
                            }
                            OutlinedButton(onClick = { sortMode = (sortMode + 1) % 3 }, enabled = !busy) {
                                Text("Sort")
                            }
                        }
                        if (entries.isNotEmpty()) {
                            TextButton(onClick = {
                                if (selected.size == entries.size) selected.clear()
                                else { selected.clear(); selected.addAll(entries.map { it.name }) }
                            }, enabled = !busy) {
                                Text(if (selected.size == entries.size) "Clear selection" else "Select all")
                            }
                        }
                        if (selected.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("${selected.size} selected", modifier = Modifier.weight(1f))
                                OutlinedButton(onClick = { downloadSelected() }, enabled = !busy) { Text("Download") }
                                if (!rootAccess) OutlinedButton(onClick = { deleteDialog = true }, enabled = !busy) { Text("Delete") }
                                if (!rootAccess && selected.size == 1) OutlinedButton(onClick = {
                                    renameOriginal = selected.first()
                                    renameName = renameOriginal
                                    renameDialog = true
                                }, enabled = !busy) { Text("Rename") }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (busy) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text(status.ifEmpty { "Working…" }, style = MaterialTheme.typography.bodySmall)
                            }
                        } else if (status.isNotEmpty()) {
                            Text(status, style = MaterialTheme.typography.bodySmall, color = Color(0xFFB9C7D8))
                        }
                        Spacer(Modifier.height(8.dp))
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            item {
                                if (path != "/") {
                                    OutlinedButton(onClick = { up() }, enabled = !busy) { Text("↑  Parent folder") }
                                }
                            }
                            val visible = entries.filter { it.name.contains(query, ignoreCase = true) }
                                .sortedWith(when (sortMode) {
                                    1 -> compareByDescending<RemoteEntry> { it.dir == true }.thenByDescending { it.size }
                                    2 -> compareByDescending<RemoteEntry> { it.dir == true }.thenByDescending { it.mtime }
                                    else -> compareByDescending<RemoteEntry> { it.dir == true }.thenBy { it.name.lowercase() }
                                })
                            items(visible, key = { it.name }) { entry ->
                                val marked = entry.name in selected
                                Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                    Row(Modifier.fillMaxWidth().clickable(enabled = !busy) {
                                        openEntry(entry)
                                    }.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = marked, onCheckedChange = {
                                            if (it) selected.add(entry.name) else selected.remove(entry.name)
                                        }, enabled = !busy)
                                        Text(if (entry.dir == true) "📁" else if (entry.dir == null) "📂" else fileEmoji(entry.name), modifier = Modifier.padding(horizontal = 8.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(entry.name, style = MaterialTheme.typography.bodyLarge)
                                            Text(when (entry.dir) { true -> "Folder"; false -> Formatter.formatShortFileSize(this@IosFilesActivity, entry.size); null -> "Tap to open or download" },
                                                style = MaterialTheme.typography.bodySmall, color = Color(0xFF9BAEC3))
                                        }
                                        Text("Open  ›", color = Color(0xFF79B8FF), maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                    if (folderDialog) AlertDialog(
                        onDismissRequest = { folderDialog = false },
                        title = { Text("Create folder") },
                        text = { OutlinedTextField(value = folderName, onValueChange = { folderName = it },
                            singleLine = true, label = { Text("Folder name") }) },
                        confirmButton = { TextButton(onClick = { createFolder(folderName); folderDialog = false }) { Text("Create") } },
                        dismissButton = { TextButton(onClick = { folderDialog = false }) { Text("Cancel") } },
                    )
                    if (renameDialog) AlertDialog(
                        onDismissRequest = { renameDialog = false },
                        title = { Text("Rename item") },
                        text = { OutlinedTextField(value = renameName, onValueChange = { renameName = it },
                            singleLine = true, label = { Text("New name") }) },
                        confirmButton = { TextButton(onClick = {
                            renameSelected(renameOriginal, renameName)
                            renameDialog = false
                        }) { Text("Rename") } },
                        dismissButton = { TextButton(onClick = { renameDialog = false }) { Text("Cancel") } },
                    )
                    if (deleteDialog) AlertDialog(
                        onDismissRequest = { deleteDialog = false },
                        title = { Text("Delete selected items?") },
                        text = { Text("This removes ${selected.size} item(s) from the connected iOS device.") },
                        confirmButton = { TextButton(onClick = { deleteSelected(); deleteDialog = false }) { Text("Delete") } },
                        dismissButton = { TextButton(onClick = { deleteDialog = false }) { Text("Cancel") } },
                    )
                }
            }
        }
    }

    private fun join(dir: String, name: String) = if (dir == "/") "/$name" else "$dir/$name"
    private fun up() { if (path == "/") finish() else refresh(path.substringBeforeLast('/').ifEmpty { "/" }) }

    /** A single tap opens a directory, or downloads a file straight to Download/Un1box. */
    private fun openEntry(entry: RemoteEntry) {
        val target = join(path, entry.name)
        busy = true
        status = "Opening ${entry.name}…"
        io.execute {
            val temp = File(cacheDir, "ios-open-${System.nanoTime()}")
            try {
                val children = FilesLink.use(applicationContext, socket) { it.open(target) }
                if (children != null) {
                    selected.clear()
                    path = target
                    entries = children
                    status = if (children.isEmpty()) "This folder is empty." else "${children.size} item(s) · tap an item to open or download"
                } else {
                    FilesLink.use(applicationContext, socket) { it.pull(target, temp) }
                    saveToDownloads(this@IosFilesActivity, temp, entry.name)
                    status = "Downloaded ${entry.name} to Download/Un1box."
                }
            } catch (e: Exception) {
                status = "Could not open or download ${entry.name}: ${e.message}"
            } finally {
                temp.delete()
                busy = false
            }
        }
    }

    private fun refresh(dir: String) {
        if (socket.isEmpty()) return
        busy = true; status = "Loading $dir…"; selected.clear()
        io.execute {
            try {
                val result = FilesLink.use(applicationContext, socket) {
                    rootAccess = it.rootAccess
                    it.list(dir)
                }
                entries = result
                path = dir
                status = if (result.isEmpty()) "This folder is empty." else "${result.size} item(s) · tap an item to open or download"
            } catch (e: Exception) { status = "Could not open folder: ${e.message}" }
            busy = false
        }
    }

    private fun createFolder(raw: String) {
        val name = raw.trim()
        if (name.isEmpty() || name.contains('/') || name == "." || name == "..") {
            status = "Enter a valid folder name."; return
        }
        busy = true
        io.execute {
            try {
                FilesLink.use(applicationContext, socket) { it.mkdir(join(path, name)) }
                status = "Folder created."
                val updated = FilesLink.use(applicationContext, socket) { it.list(path) }
                entries = updated
            } catch (e: Exception) { status = "Could not create folder: ${e.message}" }
            busy = false
        }
    }

    private fun upload(uris: List<Uri>) {
        busy = true; status = "Preparing upload…"
        io.execute {
            var done = 0
            try {
                for (uri in uris) {
                    val name = safeName(displayName(uri))
                    val temp = File(cacheDir, "ios-upload-${System.nanoTime()}")
                    try {
                        val input = contentResolver.openInputStream(uri) ?: error("Cannot read $name")
                        input.use { source -> temp.outputStream().use { target -> source.copyTo(target) } }
                        val remote = uniqueName(FilesLink.use(applicationContext, socket) { it.list(path) }, name)
                        FilesLink.use(applicationContext, socket) { it.push(temp, join(path, remote)) }
                    } finally { temp.delete() }
                    done++
                    status = "Uploaded $done of ${uris.size}"
                }
                status = "Uploaded $done file(s)."
                entries = FilesLink.use(applicationContext, socket) { it.list(path) }
            } catch (e: Exception) { status = "Uploaded $done, then failed: ${e.message}" }
            busy = false
        }
    }

    private fun downloadSelected() {
        val names = selected.toList()
        val files = entries.filter { it.name in names && it.dir != true }
        if (files.isEmpty()) { status = "Select one or more files to download."; return }
        busy = true; status = "Preparing downloads…"
        io.execute {
            var done = 0
            try {
                for (entry in files) {
                    val temp = File(cacheDir, "ios-download-${System.nanoTime()}")
                    try {
                        FilesLink.use(applicationContext, socket) { it.pull(join(path, entry.name), temp) }
                        saveToDownloads(this, temp, entry.name)
                    } finally { temp.delete() }
                    done++
                    status = "Downloaded $done of ${files.size}"
                }
                status = "Downloaded $done file(s) to Download/Un1box."
                selected.clear()
            } catch (e: Exception) { status = "Downloaded $done, then failed: ${e.message}" }
            busy = false
        }
    }

    private fun renameSelected(oldName: String, rawNewName: String) {
        val newName = safeName(rawNewName.trim())
        if (newName.isBlank() || newName == "." || newName == ".." || newName.contains('/')) {
            status = "Enter a valid name."
            return
        }
        if (newName == oldName) return
        busy = true
        status = "Renaming…"
        io.execute {
            try {
                FilesLink.use(applicationContext, socket) {
                    it.rename(join(path, oldName), join(path, newName))
                }
                selected.clear()
                entries = FilesLink.use(applicationContext, socket) { it.list(path) }
                status = "Renamed to $newName."
            } catch (e: Exception) {
                status = "Could not rename item: ${e.message}"
            }
            busy = false
        }
    }

    private fun deleteSelected() {
        val names = selected.toList()
        if (names.isEmpty()) return
        busy = true; status = "Deleting…"
        io.execute {
            var done = 0
            try {
                for (name in names) {
                    FilesLink.use(applicationContext, socket) { it.remove(join(path, name)) }
                    done++
                }
                selected.clear()
                entries = FilesLink.use(applicationContext, socket) { it.list(path) }
                status = "Deleted $done item(s)."
            } catch (e: Exception) { status = "Deleted $done, then failed: ${e.message}" }
            busy = false
        }
    }

    /**
     * Copy the read-only AFC2 filesystem into Android/data/.../files.
     * Traversal is bounded and excludes live virtual filesystems.
     */
    private fun exportIosRoot() {
        if (!rootAccess || socket.isEmpty()) {
            status = "Full iOS root export requires an AFC2 connection."
            return
        }
        busy = true
        status = "Preparing iOS root export…"
        io.execute {
            val base = getExternalFilesDir(null) ?: filesDir
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
            val destination = File(base, "iOS/Root-" + stamp)
            val counts = intArrayOf(0, 0, 0) // files, folders, skipped/failed
            try {
                if (!destination.mkdirs() && !destination.isDirectory) error("Cannot create export folder")
                FilesLink.use(applicationContext, socket) { session ->
                    fun copyDirectory(remoteDir: String, localDir: File, depth: Int) {
                        if (depth > 24 || counts[0] + counts[1] >= 50000) {
                            counts[2]++
                            return
                        }
                        val children = session.open(remoteDir) ?: run {
                            counts[2]++
                            return
                        }
                        if (!localDir.exists() && !localDir.mkdirs()) {
                            counts[2]++
                            return
                        }
                        counts[1]++
                        for (entry in children) {
                            if (entry.name.isBlank() || entry.name == "." || entry.name == ".." ||
                                entry.name.contains('/') || entry.name.any { it.toInt() == 92 }) {
                                counts[2]++
                                continue
                            }
                            if (remoteDir == "/" && entry.name in setOf("dev", "proc", "sys")) {
                                counts[2]++
                                continue
                            }
                            if (counts[0] + counts[1] >= 50000) {
                                counts[2]++
                                return
                            }
                            val safeName = entry.name.map { ch ->
                                if (ch.isISOControl() || (ch == ':' || ch == '*' || ch == '?' || ch == '"' || ch == '<' || ch == '>' || ch == '|') || ch.toInt() == 92) '_' else ch
                            }.joinToString("").ifBlank { "_" }
                            val remote = if (remoteDir == "/") "/" + entry.name else remoteDir + "/" + entry.name
                            val local = File(localDir, safeName)
                            val nested = runCatching { session.open(remote) }.getOrNull()
                            if (nested != null) {
                                if (depth >= 24 || !local.mkdirs() && !local.isDirectory) {
                                    counts[2]++
                                } else {
                                    counts[1]++
                                    copyDirectoryChildren(remote, local, nested, depth + 1, session, counts)
                                }
                            } else {
                                runCatching { session.pull(remote, local) }
                                    .onSuccess { counts[0]++ }
                                    .onFailure { counts[2]++ }
                            }
                        }
                    }
                    copyDirectory("/", destination, 0)
                }
                status = "Export finished: " + counts[0] + " files, " + counts[1] + " folders, " +
                    counts[2] + " skipped/failed. Saved in Android/data/org.un1box.android/files/iOS/Root-" + stamp
            } catch (e: Exception) {
                status = "Root export stopped: " + e.message + ". Partial copy: " + destination.absolutePath
            } finally {
                busy = false
            }
        }
    }

    private fun copyDirectoryChildren(
        remoteDir: String, localDir: File, children: List<RemoteEntry>, depth: Int,
        session: FilesSession, counts: IntArray
    ) {
        if (depth > 24) { counts[2]++; return }
        for (entry in children) {
            if (entry.name.isBlank() || entry.name == "." || entry.name == ".." ||
                entry.name.contains('/') || entry.name.any { it.toInt() == 92 }) {
                counts[2]++
                continue
            }
            if (counts[0] + counts[1] >= 50000) { counts[2]++; return }
            val safeName = entry.name.map { ch ->
                if (ch.isISOControl() || (ch == ':' || ch == '*' || ch == '?' || ch == '"' || ch == '<' || ch == '>' || ch == '|') || ch.toInt() == 92) '_' else ch
            }.joinToString("").ifBlank { "_" }
            val remote = remoteDir + "/" + entry.name
            val local = File(localDir, safeName)
            val nested = runCatching { session.open(remote) }.getOrNull()
            if (nested != null) {
                if (depth >= 24 || !local.mkdirs() && !local.isDirectory) {
                    counts[2]++
                } else {
                    counts[1]++
                    copyDirectoryChildren(remote, local, nested, depth + 1, session, counts)
                }
            } else {
                runCatching { session.pull(remote, local) }
                    .onSuccess { counts[0]++ }
                    .onFailure { counts[2]++ }
            }
        }
    }

    private fun displayName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"

    private fun safeName(raw: String): String = raw.map { ch -> if (ch == '/' || ch == '\\' || ch.isISOControl() || ch in ":*?\"<>|") '_' else ch }.joinToString("").trim().ifEmpty { "file" }

    private fun uniqueName(current: List<RemoteEntry>, name: String): String {
        val taken = current.map { it.name }.toHashSet()
        if (name !in taken) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        var n = 1
        while (true) {
            val candidate = "${name.substring(0, dot)} ($n)${name.substring(dot)}"
            if (candidate !in taken) return candidate
            n++
        }
    }

    private fun saveToDownloads(context: Context, file: File, name: String) {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Un1box")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Could not create $name on the phone.")
        try {
            (resolver.openOutputStream(uri) ?: error("Could not write $name on the phone.")).use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            values.clear(); values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun fileEmoji(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg", "png", "gif", "heic" -> "🖼️"
        "mp4", "mov", "m4v" -> "🎬"
        "mp3", "m4a", "wav" -> "🎵"
        "zip", "deb", "ipa" -> "📦"
        else -> "📄"
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }
}
