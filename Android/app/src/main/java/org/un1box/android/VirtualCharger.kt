package org.un1box.android

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private val ChargerBlue = Color(0xFF3B9DFF)

private fun GuestHost.setVirtualUsbConnection(attached: Boolean): String =
    (this as? VirtualUsbHost)?.setVirtualUsbConnection(attached) ?: "Virtual cable control is unavailable in this screen."

/**
 * Interactive, in-app 30-pin charger scene for the iPod touch 3G/4G.
 * Battery writes go through the existing emulated PMU drive; the Android host battery is untouched.
 */
@Composable
internal fun VirtualChargerDialog(host: GuestHost, onDismiss: () -> Unit) {
    val device = host.selected
    val recordId = device?.id ?: return
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("virtual-accessories", Context.MODE_PRIVATE) }
    val levelKey = "battery.$recordId"
    val plugKey = "plugged.$recordId"
    var level by remember(recordId) { mutableIntStateOf(prefs.getInt(levelKey, 80).coerceIn(0, 100)) }
    var connected by remember(recordId) { mutableStateOf(false) }
    var busy by remember(recordId) { mutableStateOf(false) }
    var error by remember(recordId) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val connectorX = remember(recordId) { Animatable(0f) }
    val connectorY = remember(recordId) { Animatable(0f) }
    val targetY = with(density) { -42.dp.toPx() }
    val canControl = host.status == "running" || host.status == "paused"
    val supportedBoard = VirtualPowerRules.supportsCharger(device.board)
    val supportsCharging = VirtualPowerRules.supportsCharging(device.board)

    // Re-apply the saved virtual accessory state only after a guest session is active.
    LaunchedEffect(recordId, canControl) {
        if (!supportedBoard || !canControl) {
            connected = false
            return@LaunchedEffect
        }
        val savedPlugged = prefs.getBoolean(plugKey, false)
        val (cableResult, batteryResult) = withContext(Dispatchers.IO) {
            val cable = host.setVirtualUsbConnection(savedPlugged)
            val battery = if (cable.isEmpty()) {
                host.setBattery(
                    VirtualPowerRules.clampLevel(level),
                    VirtualPowerRules.chargingValue(savedPlugged && supportsCharging)
                )
            } else ""
            cable to battery
        }
        val result = cableResult.ifEmpty { batteryResult }
        connected = savedPlugged && cableResult.isEmpty() && result.isEmpty()
        if (result.isNotEmpty()) {
            if (savedPlugged && cableResult.isEmpty()) {
                val rollback = withContext(Dispatchers.IO) { host.setVirtualUsbConnection(false) }
                if (rollback.isEmpty()) {
                    prefs.edit().putBoolean(plugKey, false).apply()
                } else {
                    // Keep the persisted/UI state truthful if the cable could not be detached.
                    connected = true
                    prefs.edit().putBoolean(plugKey, true).apply()
                    error = "$result (cable rollback failed: $rollback)"
                }
            } else {
                prefs.edit().putBoolean(plugKey, false).apply()
            }
            if (error.isEmpty()) error = result
        }
        connectorY.snapTo(if (connected) targetY else 0f)
    }

    val connect: () -> Unit = {
        if (!busy && !connected && canControl && supportedBoard) {
            scope.launch {
                busy = true
                error = ""
                connectorX.animateTo(0f, tween(180))
                connectorY.animateTo(targetY, tween(420))
                val (cableResult, batteryResult) = withContext(Dispatchers.IO) {
                    val cable = host.setVirtualUsbConnection(true)
                    val battery = if (cable.isEmpty()) {
                        host.setBattery(VirtualPowerRules.clampLevel(level), VirtualPowerRules.chargingValue(supportsCharging))
                    } else ""
                    cable to battery
                }
                val result = cableResult.ifEmpty { batteryResult }
                if (result.isEmpty()) {
                    connected = true
                    prefs.edit().putBoolean(plugKey, true).apply()
                } else if (cableResult.isEmpty()) {
                    val rollback = withContext(Dispatchers.IO) { host.setVirtualUsbConnection(false) }
                    if (rollback.isEmpty()) {
                        connected = false
                        prefs.edit().putBoolean(plugKey, false).apply()
                        connectorY.animateTo(0f, tween(260))
                        error = result
                    } else {
                        connected = true
                        prefs.edit().putBoolean(plugKey, true).apply()
                        error = "$result (cable rollback failed: $rollback)"
                    }
                } else {
                    connected = false
                    prefs.edit().putBoolean(plugKey, false).apply()
                    error = result
                    connectorY.animateTo(0f, tween(260))
                }
                busy = false
            }
        }
    }

    val disconnect: () -> Unit = {
        if (!busy && connected && canControl) {
            scope.launch {
                busy = true
                error = ""
                val (batteryResult, cableResult) = withContext(Dispatchers.IO) {
                    val battery = host.setBattery(VirtualPowerRules.clampLevel(level), VirtualPowerRules.chargingValue(false))
                    val cable = host.setVirtualUsbConnection(false)
                    battery to cable
                }
                if (cableResult.isEmpty()) {
                    connected = false
                    prefs.edit().putBoolean(plugKey, false).apply()
                    connectorY.animateTo(0f, tween(360))
                    connectorX.animateTo(0f, tween(180))
                    if (batteryResult.isNotEmpty()) error = batteryResult
                } else {
                    error = cableResult.ifEmpty { batteryResult }
                }
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Text(if (supportsCharging) "⚡" else "🔌", style = MaterialTheme.typography.headlineMedium, color = ChargerBlue) },
        title = { Text("iPod original-style charger", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    when {
                        !supportedBoard -> "This accessory scene is for iPod touch 3G and 4G."
                        !canControl -> "Start the emulated iPod first to connect its virtual charger."
                        connected && supportsCharging -> "Charger connected; the emulated PMU accepted the charging state."
                        connected -> "Cable connected. This iPod touch 4G engine profile has no charger-current model yet."
                        else -> "Drag the 30-pin plug into the port, or tap the plug to connect automatically."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                BoxWithConstraints(
                    Modifier.fillMaxWidth().height(300.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xFF303946), Color(0xFF11161E))))
                ) {
                                        Canvas(Modifier.fillMaxSize()) {
                        val start = Offset(size.width * 0.17f, size.height * 0.80f)
                        val end = Offset(size.width * 0.50f + connectorX.value, size.height * 0.91f + connectorY.value)
                        val cable = Path().apply {
                            moveTo(start.x, start.y)
                            cubicTo(start.x + size.width * 0.28f, start.y + 18.dp.toPx(),
                                end.x - size.width * 0.22f, end.y - 22.dp.toPx(), end.x, end.y)
                        }
                        drawPath(cable, Color(0xFF252A31), style = Stroke(9.dp.toPx(), cap = StrokeCap.Round))
                        drawPath(cable, Color(0xFF59616C), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                    }
                    // A generic classic iPod silhouette, not a copy of a product photograph.
                    Box(
                        Modifier.align(Alignment.TopCenter).padding(top = 14.dp)
                            .width(154.dp).height(218.dp)
                            .clip(RoundedCornerShape(25.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFFE6E9ED), Color(0xFF9EA7B2), Color(0xFFE4E7EA))))
                    ) {
                        Box(
                            Modifier.align(Alignment.TopCenter).padding(top = 17.dp)
                                .width(126.dp).height(148.dp).clip(RoundedCornerShape(5.dp))
                                .background(Brush.verticalGradient(listOf(Color(0xFF172A3C), Color(0xFF05090E))))
                        ) {
                            Text("iPod", Modifier.align(Alignment.TopCenter).padding(top = 14.dp),
                                color = Color(0xFFB8C7D8), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(if (connected && supportsCharging) "Charging" else if (connected) "Connected" else "Ready",
                                Modifier.align(Alignment.Center).padding(top = 20.dp),
                                color = if (connected) Color(0xFF72C6FF) else Color(0xFF9AA7B5),
                                style = MaterialTheme.typography.labelMedium)
                        }
                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 9.dp).size(43.dp)
                            .clip(RoundedCornerShape(50)).background(Color(0xFFD2D7DD))) {
                            Box(Modifier.align(Alignment.Center).size(15.dp).clip(RoundedCornerShape(50))
                                .background(Color(0xFFADB5BE)))
                        }
                        // 30-pin port at the bottom edge.
                        Box(Modifier.align(Alignment.BottomCenter).offset(y = 5.dp)
                            .width(42.dp).height(11.dp).clip(RoundedCornerShape(3.dp))
                            .background(Color(0xFF171B20)))
                    }
                    // Wall adapter.
                    Box(
                        Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 28.dp)
                            .width(66.dp).height(45.dp).clip(RoundedCornerShape(9.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFFF2F4F6), Color(0xFFB8C0C9))))
                    ) {
                        Text("USB", Modifier.align(Alignment.Center), color = Color(0xFF59616C),
                            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Box(Modifier.align(Alignment.TopEnd).padding(end = 7.dp, top = 7.dp).size(4.dp)
                            .clip(RoundedCornerShape(50)).background(ChargerBlue))
                    }
                    // Movable 30-pin connector. A tap performs the same animated connection as a drag.
                    Box(
                        Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
                            .offset { IntOffset(connectorX.value.roundToInt(), connectorY.value.roundToInt()) }
                            .width(42.dp).height(24.dp)
                            .pointerInput(recordId, connected, busy, canControl, level) {
                                detectDragGestures(
                                    onDragEnd = {
                                        val threshold = with(density) { 24.dp.toPx() }
                                        if (connectorY.value < -threshold && abs(connectorX.value) < threshold) connect()
                                        else scope.launch {
                                            connectorX.animateTo(0f, tween(180))
                                            connectorY.animateTo(if (connected) targetY else 0f, tween(180))
                                        }
                                    },
                                    onDragCancel = {
                                        scope.launch {
                                            connectorX.animateTo(0f, tween(180))
                                            connectorY.animateTo(if (connected) targetY else 0f, tween(180))
                                        }
                                    }
                                ) { change, drag ->
                                    change.consume()
                                    scope.launch {
                                        connectorX.snapTo((connectorX.value + drag.x).coerceIn(-100f, 100f))
                                        connectorY.snapTo((connectorY.value + drag.y).coerceIn(-130f, 24f))
                                    }
                                }
                            }
                            .clickable(enabled = !busy && !connected && canControl && supportedBoard) { connect() }
                    ) {
                        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFFE6EBF0), Color(0xFF788491), Color(0xFFD8DEE5))))) {
                            Row(Modifier.align(Alignment.Center).padding(horizontal = 5.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                repeat(8) {
                                    Box(Modifier.width(2.dp).height(8.dp).clip(RoundedCornerShape(1.dp)).background(Color(0xFF515D69)))
                                }
                            }
                        }
                        Box(Modifier.align(Alignment.CenterStart).offset(x = (-5).dp).width(9.dp).height(18.dp)
                            .clip(RoundedCornerShape(3.dp)).background(Color(0xFF252B33)))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Battery", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.weight(1f))
                    Text("$level%", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = level.toFloat(),
                    onValueChange = {
                        level = VirtualPowerRules.clampLevel(it.roundToInt())
                        prefs.edit().putInt(levelKey, level).apply()
                    },
                    onValueChangeFinished = {
                        if (canControl) scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                host.setBattery(level, VirtualPowerRules.chargingValue(connected && supportsCharging))
                            }
                            if (result.isNotEmpty()) error = result
                        }
                    },
                    valueRange = 0f..100f,
                    enabled = canControl && !busy
                )
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Text("Virtual accessory only. It never changes the Android phone's real battery or charger state.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            if (connected) {
                Button(onClick = disconnect, enabled = !busy && canControl,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(if (busy) "Please wait…" else "Unplug") }
            } else {
                Button(onClick = connect, enabled = !busy && canControl && supportedBoard) { Text(if (busy) "Connecting…" else "Auto-connect") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
