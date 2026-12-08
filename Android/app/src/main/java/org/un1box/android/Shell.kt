package org.un1box.android

import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

enum class Screen { LOADING, SETUP, HOME, FULLSCREEN, SETTINGS, CARRIER, SCREEN_SCALING, STORE, JAILBREAK, HITCH, DETAILS }

/** What the screens read from and ask of the activity, which owns the worker and its lifecycle. */
interface GuestHost {
    val status: String
    val sessionOwned: Boolean
    val displayAsleep: Boolean
    val busy: Boolean
    val devices: List<DeviceSummary>
    val selected: DeviceSummary?
    val error: String
    val settings: AppSettings
    val carrier: CarrierController
    val transfer: TransferState?
    val logsBusy: Boolean
    val perf: PerfSnapshot
    val profileRecording: Boolean
    val profileAutomatic: Boolean
    val profileBusy: Boolean
    val profileNotice: String
    val recoveryInfo: String
    val recoveryOutput: String
    val recoveryToolsBusy: Boolean
    val recoveryToolsAvailable: Boolean
    val recoveryToolsInRecovery: Boolean
    val recoveryDiagnosticOnly: Boolean
    fun refreshRecoveryTools()
    fun exitRecovery()
    fun rebootRecovery()
    fun runRecoveryCommand(command: String)
    fun pickRecoveryFile()
    val storeInstalling: Boolean
    /** The engine can save this guest's state (Save & Stop); false until supported on this host. */
    val canSaveState: Boolean
    fun dismissError()
    fun start()
    fun recover()
    /** Cold boot through the emulated iPod's Home/Power inputs: recovery or dfu. */
    fun bootMode(mode: String)
    fun stop()
    fun forceStop()
    fun saveAndStop()
    fun setPaused(paused: Boolean)
    fun button(id: Int, down: Boolean)
    /** Fake drives for the fullscreen menu: "" when the engine queued the write, else what to show. */
    fun setBattery(level: Int, charging: Int): String
    fun fakeCall(number: String): String
    fun endFakeCall(): String
    fun fakeSms(number: String, text: String): String
    fun pulse(id: Int)
    fun screenshot()
    fun navigate(screen: Screen)
    fun openDevices()
    fun openDetails(device: DeviceSummary)
    fun openHitch()
    fun selectDevice(id: String)
    fun renameDevice(id: String, name: String)
    fun deleteDevice(id: String)
    fun exportDevice(device: DeviceSummary)
    fun importDevice()
    fun cancelTransfer()
    fun addDevice()
    fun toggleProfile()
    fun exportLogs()
    /** True while the engine copies a presented frame on a worker (its default). */
    val presentAsync: Boolean
    fun usePresentAsync(on: Boolean)
    /** True while the frame block models a transfer's full hardware span (its default). */
    val faithfulScaler: Boolean
    fun useFaithfulScaler(on: Boolean)
    /** True while this phone's cameras feed the emulated device; read at guest start. */
    val camera: Boolean
    fun useCamera(on: Boolean)
    /** What the guest's camera is doing, from the worker: the sensor it is on and the frames it has taken. */
    val cameraStatus: String

    /** What the worker and the engine's microphone ring are doing, for the Settings row. */
    val microphoneStatus: String
    /** True while this phone's microphone feeds the emulated device's capture port; read at guest start. */
    val microphone: Boolean
    fun useMicrophone(on: Boolean)
    fun enableMicrophone()
    fun pickGuestTools()
    fun openLicenses()
    fun openPreparation()
    fun applySettings()
}

internal val GuestHost.running get() = status == "running"
internal val GuestHost.paused get() = status == "paused"
internal val GuestHost.active get() = status in listOf("running", "paused", "starting", "stopping")

/**
 * A labelled control for the session dock: the glyph sits on its own tile, so the eye reads the
 * row as a set of buttons rather than a list of words. [primary] fills that tile with the app's
 * gradient, which is reserved for the one control a session is usually asking for.
 */
@Composable
internal fun DockButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                        enabled: Boolean = true, tint: Color = MaterialTheme.colorScheme.onSurface, tag: String? = null,
                        primary: Boolean = false) {
    val interaction = remember { MutableInteractionSource() }
    val onChrome = LocalIosOnChrome.current
    val dark = Ios6.isDark()
    val shape = RoundedCornerShape(8.dp)
    Column(modifier.pressFeedback(interaction, enabled).clip(shape)
        .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
        .then(if (tag != null) Modifier.testTag(tag) else Modifier).semantics(mergeDescendants = true) { contentDescription = label }
        .padding(horizontal = 2.dp, vertical = 4.dp).alpha(if (enabled) 1f else 0.4f),
        horizontalAlignment = Alignment.CenterHorizontally) {
        // A toolbar key: blue lacquer for the one action a session usually wants, silver for the rest.
        Box(Modifier.size(40.dp).ios6Lacquer(shape,
            if (onChrome) Ios6.BarButtonTop else if (primary) Ios6.ButtonTop else if (dark) Color(0xFF4A4A4E) else Ios6.GrayButtonTop,
            if (onChrome) Ios6.BarButtonBottom else if (primary) Ios6.ButtonBottom else if (dark) Color(0xFF26262A) else Ios6.GrayButtonBottom,
            if (onChrome) Color(0xFF163E6E) else if (primary) Ios6.ButtonEdge else Ios6.GrayButtonEdge),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = if (primary || onChrome) Color.White else if (dark) Color.White else Ios6.Ink)
        }
        Spacer(Modifier.height(3.dp))
        Text(label, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = if (primary) Color.White else if (onChrome) Color.White else if (dark) Color.White else Ios6.Ink,
            maxLines = 1, textAlign = TextAlign.Center)
    }
}

/** A dismissible error card in iOS 6's red lacquer; long messages expand on tap. */
@Composable
internal fun ErrorBanner(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    AnimatedVisibility(message.isNotEmpty(), modifier) {
        var expanded by remember(message) { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().testTag("session_error").clickable { expanded = !expanded }
            .ios6Lacquer(RoundedCornerShape(10.dp), Color(0xFFE06A60), Color(0xFF9E2119), Color(0xFF70140E))
            .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(24.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Warning, null, Modifier.size(15.dp), tint = Color.White)
            }
            Spacer(Modifier.width(10.dp))
            Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall.copy(color = Color.White),
                maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Filled.Close, "Dismiss", Modifier.size(15.dp), tint = Color.White)
            }
        }
    }
}

/** A round lacquered control drawn over the guest screen, as iOS draws its lock-screen buttons. */
@Composable
internal fun ScreenAction(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).clip(CircleShape)
            .drawBehind {
                drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.32f), Color.White.copy(alpha = 0.06f))))
                drawCircle(Color.White.copy(alpha = 0.45f), radius = size.minDimension * 0.46f,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.2f))
                drawCircle(Color.White.copy(alpha = 0.55f), radius = size.minDimension * 0.49f,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
            }
            .clickable(onClick = onClick).then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(32.dp), tint = Color.White)
        }
        Spacer(Modifier.height(10.dp))
        Text(label, style = MaterialTheme.typography.labelLarge.copy(color = Color.White, fontWeight = FontWeight.Bold),
            textAlign = TextAlign.Center)
    }
}

internal fun statusLabel(status: String) = when (status) {
    "running" -> "Running"; "starting" -> "Starting"; "paused" -> "Paused"; "stopping" -> "Shutting down"
    "failed" -> "Stopped unexpectedly"; else -> "Off"
}

/** Dialogs get their own window, so they repeat the activity's opt-in to expose test tags as resource ids. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal val DialogTags = Modifier.semantics { testTagsAsResourceId = true }


/** Compact 3uTools-inspired host panel for the connected physical device. */
@Composable
internal fun RecoveryToolsPanel(host: GuestHost, modifier: Modifier = Modifier) {
    var dialogOpen by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var command by remember { mutableStateOf("printenv") }
    var consoleHistory by remember { mutableStateOf(emptyList<String>()) }
    var cydiaInfoOpen by remember { mutableStateOf(false) }
    LaunchedEffect(host.recoveryDiagnosticOnly) { if (host.recoveryDiagnosticOnly) selectedTab = 0 }
    LaunchedEffect(host.recoveryOutput) {
        if (host.recoveryOutput.isNotBlank() && consoleHistory.lastOrNull() != host.recoveryOutput) {
            consoleHistory = (consoleHistory + host.recoveryOutput).takeLast(60)
        }
    }
    val blue = Color(0xFF1E88E5)
    val deepBlue = Color(0xFF0D47A1)
    val terminal = Color(0xFF101418)
    val activeTab = if (host.recoveryDiagnosticOnly) 0 else selectedTab
    val infoLines = host.recoveryInfo.lines().filter { it.isNotBlank() }
    val mode = when {
        host.recoveryInfo.contains("MODE: Recovery", ignoreCase = true) -> "Recovery Mode"
        host.recoveryInfo.contains("MODE: DFU", ignoreCase = true) -> "DFU Mode"
        else -> "Waiting for device"
    }
    val connected = mode != "Waiting for device"
    Card(modifier.widthIn(max = 310.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFF7FAFE)),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp), shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(deepBlue, blue)))
            .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("3uTools Mini", color = Color.White, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(if (connected) "● Connected" else "● Waiting",
                color = if (connected) Color(0xFFB9F6CA) else Color(0xFFFFE082),
                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(6.dp))
            TextButton(onClick = host::refreshRecoveryTools, enabled = !host.recoveryToolsBusy) { Text("↻", color = Color.White) }
            Button(onClick = { dialogOpen = true },
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = deepBlue),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp)) { Text("Open", fontWeight = FontWeight.Bold) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(
                if (mode == "Recovery Mode") Color(0xFF2EAD62) else if (mode == "DFU Mode") Color(0xFFFFA000) else Color.Gray))
            Spacer(Modifier.width(7.dp))
            Text(if (connected) "Connected - $mode" else mode, color = Color(0xFF263238),
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        }
    }
    if (cydiaInfoOpen) {
        AlertDialog(
            onDismissRequest = { cydiaInfoOpen = false },
            title = { Text("Cydia installer") },
            text = {
                Text("This is the standard Un1box build, which prepares clean firmware. The jailbreak build is required to prepare a Cydia-enabled restore image. The connected Recovery device has not been modified.")
            },
            confirmButton = {
                TextButton(onClick = { cydiaInfoOpen = false }) { Text("OK") }
            }
        )
    }
    if (dialogOpen) {
        AlertDialog(
            modifier = DialogTags.testTag("mini_3utools_dialog"),
            onDismissRequest = { if (!host.recoveryToolsBusy) dialogOpen = false },
            title = {
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(deepBlue, blue))).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("3uTools Mini", color = Color.White, fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text(if (connected) "● $mode" else "● Offline",
                            color = if (connected) Color(0xFFB9F6CA) else Color(0xFFFFE082),
                            style = MaterialTheme.typography.labelSmall)
                    }
                    TabRow(selectedTabIndex = activeTab, containerColor = Color(0xFFEAF3FC), contentColor = deepBlue) {
                        (if (host.recoveryDiagnosticOnly) listOf("iDevice") else listOf("iDevice", "Toolbox", "Console")).forEachIndexed { index, label ->
                            Tab(selected = activeTab == index, onClick = { selectedTab = index },
                                text = { Text(label, fontWeight = if (activeTab == index) FontWeight.Bold else FontWeight.Normal) })
                        }
                    }
                }
            },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState())) {
                    when (activeTab) {
                        0 -> {
                            Text("DEVICE INFORMATION", color = deepBlue, fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelMedium)
                            Spacer(Modifier.height(8.dp))
                            if (infoLines.isEmpty()) Text("Waiting for device information…", style = MaterialTheme.typography.bodyMedium)
                            else infoLines.forEach { line ->
                                val split = line.split(":", limit = 2)
                                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
                                    Text(split.first().trim(), modifier = Modifier.width(112.dp), color = Color(0xFF607D8B),
                                        style = MaterialTheme.typography.labelMedium)
                                    Text(split.getOrElse(1) { "" }.trim().ifEmpty { line }, modifier = Modifier.weight(1f),
                                        color = Color(0xFF263238), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                }
                                HorizontalDivider(color = Color(0xFFE4EAF0))
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("Mode: $mode", color = deepBlue, fontWeight = FontWeight.SemiBold)
                            if (host.recoveryDiagnosticOnly) {
                                Spacer(Modifier.height(10.dp))
                                Text(if (host.selected?.board == "n18ap") "Read-only identification: iPod touch 3G · iOS 5.1.1" else "Read-only identification: iPod touch 4G · iOS 6.1.6",
                                    color = deepBlue, fontWeight = FontWeight.SemiBold)
                                Text("Recovery/DFU launch, console commands and file transfer are unavailable for this kboot-only model.",
                                    color = Color(0xFF9A6500), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        1 -> {
                            Text("QUICK TOOLS", color = deepBlue, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = host::exitRecovery, enabled = host.recoveryToolsInRecovery && !host.recoveryToolsBusy,
                                modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = blue)) {
                                Text("Exit Recovery Mode")
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { host.runRecoveryCommand("reboot") },
                                    enabled = host.recoveryToolsInRecovery && !host.recoveryToolsBusy, modifier = Modifier.weight(1f)) { Text("Reboot") }
                                OutlinedButton(onClick = { host.runRecoveryCommand("halt") },
                                    enabled = host.recoveryToolsInRecovery && !host.recoveryToolsBusy, modifier = Modifier.weight(1f)) { Text("Power Off") }
                            }
                            Text("CUSTOM BOOT-ARGS", color = deepBlue, fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { host.runRecoveryCommand("setenv boot-args -v") },
                                    enabled = host.recoveryToolsInRecovery && !host.recoveryToolsBusy, modifier = Modifier.weight(1f)) { Text("Verbose -v") }
                                OutlinedButton(onClick = { host.runRecoveryCommand("setenv boot-args \"\"") },
                                    enabled = host.recoveryToolsInRecovery && !host.recoveryToolsBusy, modifier = Modifier.weight(1f)) { Text("Normal Boot") }
                            }
                            OutlinedButton(onClick = { host.runRecoveryCommand("saveenv") },
                                enabled = host.recoveryToolsInRecovery && !host.recoveryToolsBusy, modifier = Modifier.fillMaxWidth()) {
                                Text("Save NVRAM settings")
                            }
                            OutlinedButton(onClick = host::pickRecoveryFile,
                                enabled = host.recoveryToolsInRecovery && !host.recoveryToolsBusy, modifier = Modifier.fillMaxWidth()) {
                                Text("Send Payload / IMG3 (.img3 / .bin)")
                            }
                            OutlinedButton(
                                onClick = { if (BuildConfig.JAILBREAK) host.openPreparation() else cydiaInfoOpen = true },
                                enabled = host.recoveryToolsInRecovery && !host.recoveryToolsBusy && !host.recoveryDiagnosticOnly,
                                modifier = Modifier.fillMaxWidth().testTag("physical_cydia_prepare_firmware")
                            ) {
                                Text(if (BuildConfig.JAILBREAK) "Cydia — prepare jailbreak firmware" else "Install Cydia")
                            }
                            Text(
                                if (BuildConfig.JAILBREAK)
                                    "This jailbreak build can prepare a Cydia-enabled restore image. Preparation does not install it on the connected device; restore is a separate, data-erasing operation."
                                else
                                    "This standard build creates clean firmware. Cydia is available through the separate jailbreak build's firmware-preparation workflow.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF9A6500),
                                modifier = Modifier.padding(top = 6.dp)
                            )
                            Text("Firmware upload and NVRAM changes are enabled only in a verified Recovery session.",
                                style = MaterialTheme.typography.bodySmall, color = Color(0xFF607D8B), modifier = Modifier.padding(top = 8.dp))
                        }
                        else -> {
                            Text("IBOOT CONSOLE", color = deepBlue, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("help", "printenv", "saveenv").forEach { quick ->
                                    TextButton(onClick = { host.runRecoveryCommand(quick) },
                                        enabled = host.recoveryToolsInRecovery && !host.recoveryToolsBusy) { Text(quick) }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("fsboot", "go", "reboot").forEach { quick ->
                                    TextButton(onClick = {
                                        if (quick == "go") command = "go " else host.runRecoveryCommand(quick)
                                    }, enabled = host.recoveryToolsInRecovery && !host.recoveryToolsBusy) { Text(quick) }
                                }
                            }
                            OutlinedTextField(value = command,
                                onValueChange = { if (it.length <= 512 && '\n' !in it && '\r' !in it) command = it },
                                modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Enter iBoot command") })
                            Button(onClick = { host.runRecoveryCommand(command) },
                                enabled = host.recoveryToolsInRecovery && !host.recoveryToolsBusy && command.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = blue)) { Text("Send command") }
                            Spacer(Modifier.height(10.dp))
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(terminal).padding(10.dp)) {
                                Text("RECOVERY CONSOLE", color = Color(0xFF80CBC4),
                                    style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                if (consoleHistory.isEmpty()) {
                                    Text("Waiting for command output…", color = Color(0xFFB9F6CA),
                                        style = MaterialTheme.typography.bodySmall)
                                } else {
                                    consoleHistory.forEach { response ->
                                        Text(response, color = Color(0xFFB9F6CA),
                                            style = MaterialTheme.typography.bodySmall)
                                        Spacer(Modifier.height(4.dp))
                                    }
                                }
                            }
                        }
                    }
                    if (host.recoveryToolsBusy) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = blue)
                    }
                    if (mode == "DFU Mode") Text(
                        "DFU is a SecureROM state. iBoot console commands and file upload are disabled until Recovery is reached.",
                        Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = Color(0xFF9A6500))
                }
            },
            confirmButton = { TextButton(onClick = { dialogOpen = false }, enabled = !host.recoveryToolsBusy) { Text("Close") } }
        )
    }
}
