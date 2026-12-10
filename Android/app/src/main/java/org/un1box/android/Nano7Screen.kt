package org.un1box.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Dedicated Nano 7 control page. It deliberately does not route through the
 * LightTouch/iOS guest session: the NanoEmu executable is a separate backend.
 * Until a validated RetailOS snapshot and a real display/input runner exist,
 * the page offers an engine probe but never pretends that a guest can boot.
 */
@Composable
internal fun Nano7Screen(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val packaged = remember { Nano7Backend.isPackaged(context) }
    var checking by remember { mutableStateOf(false) }
    var probeResult by remember { mutableStateOf<String?>(null) }
    var probeFailed by remember { mutableStateOf(false) }
    var displayChecking by remember { mutableStateOf(false) }
    var displayResult by remember { mutableStateOf<String?>(null) }
    var displayFailed by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag("nano7_screen")
        ) {
            Ios6NavBar(
                title = "iPod nano 7G",
                subtitle = "NanoEmu · ARM64",
                end = { Ios6BarButton(label = "Done", onClick = onDismiss, tag = "nano7_close") }
            )
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("NANO 7", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold)
                        Text("iPod nano (7th generation)", style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold)
                        Text("Dedicated emulator profile · not an iPhone/iPod touch firmware target",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot("paused")
                            Spacer(Modifier.width(8.dp))
                            Text(if (packaged) "NanoEmu engine packaged" else "NanoEmu engine not included",
                                style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }

                Text("ENGINE CHECK", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("ARM64 QEMU executable", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (packaged) "The executable is present in this APK. Run the machine-list probe to verify that Android can launch it."
                            else "This APK does not contain the Nano7 executable. The Linux smoke test alone does not add it to an Android build.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = {
                                if (!checking && packaged) {
                                    checking = true
                                    probeResult = null
                                    probeFailed = false
                                    Thread({
                                        val result = runCatching { Nano7Backend.machineList(context) }
                                        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
                                            checking = false
                                            probeFailed = result.isFailure
                                            probeResult = result.fold(
                                                onSuccess = { output -> output.lineSequence().filter { it.contains("nano7", true) }.joinToString("\n").ifBlank { "QEMU started, but no nano7 machine name appeared in the output." } },
                                                onFailure = { it.message ?: "Engine probe failed." }
                                            )
                                        }
                                    }, "nano7-engine-probe").start()
                                }
                            },
                            enabled = packaged && !checking,
                            modifier = Modifier.fillMaxWidth().testTag("nano7_engine_probe")
                        ) {
                            if (checking) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Text("Check Nano7 engine")
                        }
                        probeResult?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall,
                                color = if (probeFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        }
                    }
                }

                Text("DISPLAY BRIDGE PREFLIGHT", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Android display backend", fontWeight = FontWeight.SemiBold)
                        Text("Check which display protocols were compiled into the ARM64 QEMU executable before wiring a private local viewer. This check does not start a guest.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(
                            onClick = {
                                if (!displayChecking && packaged) {
                                    displayChecking = true
                                    displayResult = null
                                    displayFailed = false
                                    Thread({
                                        val result = runCatching { Nano7Backend.displayBackends(context) }
                                        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
                                            displayChecking = false
                                            displayFailed = result.isFailure
                                            displayResult = result.fold(
                                                onSuccess = { it.trim().ifBlank { "QEMU returned an empty display-backend list." } },
                                                onFailure = { it.message ?: "Display probe failed." }
                                            )
                                        }
                                    }, "nano7-display-probe").start()
                                }
                            },
                            enabled = packaged && !displayChecking,
                            modifier = Modifier.fillMaxWidth().testTag("nano7_display_probe")
                        ) {
                            if (displayChecking) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Text("Check display support")
                        }
                        displayResult?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall,
                                color = if (displayFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        }
                    }
                }

                Text("SYSTEM IMAGE", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("RetailOS", fontWeight = FontWeight.SemiBold)
                            AssistChip(onClick = {}, enabled = false, label = { Text("Assets required") })
                        }
                        Text("A verified snapshot/resume bundle is still required. An IPSW or an empty virtual disk is not enough to boot this target.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Required bundle: ram-full.bin · iram.bin · overlay.bin · torn-map.bin · snap6-ctx.bin · snap6-resume.poke",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }

                Text("EMULATION STATUS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusLine("Android ARM64 build", if (packaged) "Packaged" else "Not packaged")
                        StatusLine("QEMU runtime probe", probeResult?.let { if (probeFailed) "Failed" else "Checked" } ?: "Not run")
                        StatusLine("RetailOS boot assets", "Not installed")
                        StatusLine("Display backend", when {
                            displayFailed -> "Probe failed"
                            displayResult == null -> "Not checked"
                            displayResult.contains("vnc", ignoreCase = true) -> "VNC available · viewer pending"
                            else -> "No VNC backend detected"
                        })
                        StatusLine("Touch/input bridge", "Not implemented")
                    }
                }
                Text("The Start button will become available when the guest boot bundle and Nano7 display/input runner are implemented and validated.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
