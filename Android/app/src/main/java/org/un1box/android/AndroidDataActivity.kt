package org.un1box.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import java.io.File

/**
 * Unified Android Data hub.
 *
 * The chosen SAF tree is persisted as the future shared-folder endpoint. This UI does not
 * claim that the iOS guest is mounted yet: that requires a guest filesystem bridge.
 * No AFC session is opened from this activity.
 */
@OptIn(ExperimentalMaterial3Api::class)
class AndroidDataActivity : ComponentActivity() {
    companion object {
        const val EXTRA_SOCKET = "org.un1box.android.extra.ANDROID_DATA_SOCKET"
        const val EXTRA_DEVICE_NAMES = "org.un1box.android.extra.ANDROID_DATA_DEVICE_NAMES"
        const val EXTRA_DEVICE_DETAILS = "org.un1box.android.extra.ANDROID_DATA_DEVICE_DETAILS"
        const val EXTRA_DEVICE_SELECTED = "org.un1box.android.extra.ANDROID_DATA_DEVICE_SELECTED"
        private const val PREFS = "shared_folder_settings"
        private const val PREF_TREE_URI = "tree_uri"
    }

    private var section by mutableStateOf(0)
    private var currentPath by mutableStateOf(Environment.getExternalStorageDirectory().absolutePath)
    private var currentFile by mutableStateOf(Environment.getExternalStorageDirectory())
    private var treeUri by mutableStateOf<Uri?>(null)
    private var treeRoot by mutableStateOf<DocumentFile?>(null)
    private var currentDocument by mutableStateOf<DocumentFile?>(null)
    private var rows by mutableStateOf<List<Row>>(emptyList())
    private var status by mutableStateOf("")
    private var socket by mutableStateOf("")
    private var deviceNames = emptyArray<String>()
    private var deviceDetails = emptyArray<String>()
    private var selectedDevice = ""

    private data class Row(val name: String, val directory: Boolean, val file: File? = null, val document: DocumentFile? = null)

    private val chooseFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val persisted = runCatching {
                contentResolver.takePersistableUriPermission(uri, flags)
                true
            }.getOrDefault(false)
            treeUri = uri
            treeRoot = DocumentFile.fromTreeUri(this, uri)
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_TREE_URI, uri.toString()).apply()
            currentDocument = treeRoot
            loadDocumentFolder()
            status = if (persisted) "Shared folder saved. Android access is ready; iOS guest mounting is not connected yet."
                else "Folder selected, but Android could not persist its permission. Select it again if access is lost."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        socket = intent.getStringExtra(EXTRA_SOCKET).orEmpty()
        deviceNames = intent.getStringArrayExtra(EXTRA_DEVICE_NAMES) ?: emptyArray()
        deviceDetails = intent.getStringArrayExtra(EXTRA_DEVICE_DETAILS) ?: emptyArray()
        selectedDevice = intent.getStringExtra(EXTRA_DEVICE_SELECTED).orEmpty()

        val savedUri = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_TREE_URI, null)
        if (savedUri != null) {
            runCatching {
                val restored = Uri.parse(savedUri)
                val hasGrant = contentResolver.persistedUriPermissions.any { it.uri == restored && it.isReadPermission && it.isWritePermission }
                if (hasGrant) {
                    treeUri = restored
                    treeRoot = DocumentFile.fromTreeUri(this, restored)
                } else {
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(PREF_TREE_URI).apply()
                }
            }
        }
        loadPhoneFolder(Environment.getExternalStorageDirectory())
        setContent {
            MaterialTheme {
                Scaffold(topBar = {
                    TopAppBar(title = { Text("Android Data") }, navigationIcon = {
                        TextButton(onClick = { if (section == 0 && (currentDocument != null || currentFile.absolutePath != Environment.getExternalStorageDirectory().absolutePath)) up() else finish() }) { Text("Back") }
                    })
                }) { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = section == 0, onClick = { section = 0; if (currentDocument != null) loadDocumentFolder() else loadPhoneFolder(currentFile) }, label = { Text("Android storage") })
                            FilterChip(selected = section == 1, onClick = { section = 1 }, label = { Text("Apple devices") })
                        }
                        Spacer(Modifier.height(8.dp))
                        if (section == 0) {
                            Text(currentDocument?.name ?: currentPath, style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { chooseFolder.launch(null) }) { Text(if (treeUri == null) "Choose shared folder" else "Change shared folder") }
                                if (currentDocument != null) OutlinedButton(onClick = { treeRoot?.let { currentDocument = it; loadDocumentFolder() } }) { Text("Folder root") }
                            }
                            if (treeUri != null) Text("Shared folder permission saved on this device.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                items(rows, key = { (it.document?.uri ?: it.file?.absolutePath ?: it.name).toString() }) { row ->
                                    Row(Modifier.fillMaxWidth().clickable { openRow(row) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (row.directory) "📁" else "📄", modifier = Modifier.padding(end = 12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(row.name, style = MaterialTheme.typography.bodyLarge)
                                            Text(if (row.directory) "Folder" else "File", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                                        }
                                        Text("›")
                                    }
                                    HorizontalDivider()
                                }
                            }
                        } else {
                            Text("Devices in this Un1box library", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(8.dp))
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("SHARED FOLDER", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    Text(treeRoot?.name ?: "No Android folder selected")
                                    Text(
                                        if (treeUri == null) "Choose a folder in Android storage first."
                                        else "Android permission is saved. The iOS guest filesystem bridge is the next required part; no AFC connection is used here.",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    if (treeUri != null) {
                                        OutlinedButton(onClick = {
                                            treeUri = null
                                            treeRoot = null
                                            currentDocument = null
                                            getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(PREF_TREE_URI).apply()
                                            status = "Saved shared-folder selection cleared."
                                        }) { Text("Forget shared folder") }
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text("Apple devices", style = MaterialTheme.typography.titleSmall)
                            Button(
                                onClick = {
                                    if (socket.isNotEmpty()) {
                                        startActivity(Intent(this@AndroidDataActivity, IosFilesActivity::class.java).apply {
                                            putExtra(IosFilesActivity.EXTRA_SOCKET, socket)
                                        })
                                    } else {
                                        status = "Start the selected iOS device first to browse its live filesystem."
                                    }
                                },
                                enabled = socket.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Browse live iOS filesystem")
                            }
                            Text(
                                if (socket.isNotEmpty())
                                    "Connected to the running guest. Root access is read-only when the guest service grants it."
                                else
                                    "The live iOS browser becomes available after the selected device starts. Offline disk browsing is not connected yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            if (deviceNames.isEmpty()) Text("No Apple devices have been added yet.")
                            LazyColumn(Modifier.weight(1f)) {
                                items(deviceNames.indices.toList()) { index ->
                                    val name = deviceNames[index]
                                    val details = deviceDetails.getOrNull(index).orEmpty()
                                    ListItem(
                                        headlineContent = { Text(name) },
                                        supportingContent = { Text(details) },
                                        leadingContent = { Text(if (details.contains("iPad", true)) "▣" else "📱") },
                                        trailingContent = { if (name == selectedDevice) Text("Selected", color = MaterialTheme.colorScheme.primary) }
                                    )
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun loadPhoneFolder(folder: File) {
        currentDocument = null
        currentFile = folder
        currentPath = folder.absolutePath
        val children = runCatching { folder.listFiles()?.toList() }.getOrNull()
        rows = children.orEmpty().sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
            .map { Row(it.name, it.isDirectory, file = it) }
        status = if (children == null) "This folder is restricted. Choose it with the Android folder picker if your system allows access."
            else if (children.isEmpty()) "This folder is empty." else ""
    }

    private fun loadDocumentFolder() {
        val folder = currentDocument
        if (folder == null) { rows = emptyList(); status = "Choose a folder to browse."; return }
        val children = runCatching { folder.listFiles().toList() }.getOrNull()
        rows = children.orEmpty().sortedWith(compareByDescending<DocumentFile> { it.isDirectory }.thenBy { it.name.orEmpty().lowercase() })
            .map { Row(it.name ?: "Unnamed", it.isDirectory, document = it) }
        if (children == null) status = "Cannot read this folder."
        else if (children.isEmpty()) status = "Empty folder or access restricted by Android."
        else if (status.startsWith("Shared folder saved")) Unit
        else status = ""
    }

    private fun openRow(row: Row) {
        if (row.file != null) {
            if (row.directory) loadPhoneFolder(row.file)
            else status = "File: ${row.file.absolutePath}"
        } else if (row.document != null) {
            if (row.document.isDirectory) { currentDocument = row.document; loadDocumentFolder() }
            else status = "File: ${row.document.name ?: "Unnamed"}"
        }
    }

    private fun up() {
        val doc = currentDocument
        if (doc != null) {
            val parent = doc.parentFile
            if (parent != null) { currentDocument = parent; loadDocumentFolder() }
            else { currentDocument = null; loadPhoneFolder(Environment.getExternalStorageDirectory()) }
        } else {
            val root = Environment.getExternalStorageDirectory()
            val parent = currentFile.parentFile
            if (parent != null && parent.absolutePath.startsWith(root.absolutePath)) loadPhoneFolder(parent)
            else loadPhoneFolder(root)
        }
    }
}
