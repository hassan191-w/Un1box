package org.un1box.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Original desktop-style companion utility for a virtual iPod session.
 *
 * This screen is intentionally driven by a backend observation. It never treats
 * an attached cable or a user-selected label as proof of Recovery/DFU.
 * Destructive/restore operations remain disabled until their runtime APIs exist.
 */
@Composable
internal fun VirtualComputerUtilityDialog(
    deviceName: String,
    board: String,
    observation: GuestBootObservation,
    onDismiss: () -> Unit
) {
    val state = VirtualComputerSessionRules.resolve(observation)
    val modeLabel = when (state) {
        VirtualComputerSessionState.DISCONNECTED -> "No device"
        VirtualComputerSessionState.WAITING_FOR_DEVICE -> "Waiting for device"
        VirtualComputerSessionState.RECOVERY_CONNECTED -> "Recovery detected"
        VirtualComputerSessionState.DFU_CONNECTED -> "DFU detected"
    }
    val modeColor = when (state) {
        VirtualComputerSessionState.RECOVERY_CONNECTED,
        VirtualComputerSessionState.DFU_CONNECTED -> Color(0xFF3BB273)
        VirtualComputerSessionState.WAITING_FOR_DEVICE -> Color(0xFFE0A33A)
        VirtualComputerSessionState.DISCONNECTED -> MaterialTheme.colorScheme.error
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Un1box Device Utility", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Virtual desktop • iPod service tools", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF182536)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("DEVICE SESSION", color = Color(0xFF9CB4CC), style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text(modeLabel.uppercase(), color = modeColor, style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold)
                        }
                        Text(deviceName, color = Color.White, style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold)
                        Text("Board: $board", color = Color(0xFFB8C6D6), style = MaterialTheme.typography.bodySmall)
                        Text(
                            if (observation.usbAttached) "Virtual USB cable: connected" else "Virtual USB cable: disconnected",
                            color = Color(0xFFB8C6D6), style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Text("TOOLS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold)
                UtilityToolRow("Device information", "Read board and session details", enabled = true)
                UtilityToolRow("Recovery assistant", "Requires confirmed Recovery mode",
                    enabled = state == VirtualComputerSessionState.RECOVERY_CONNECTED)
                UtilityToolRow("DFU assistant", "Requires confirmed DFU mode",
                    enabled = state == VirtualComputerSessionState.DFU_CONNECTED)
                UtilityToolRow("Firmware restore", "Restore backend is not connected yet", enabled = false)
                if (!VirtualComputerSessionRules.canOpenUtility(state)) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Text(
                            if (state == VirtualComputerSessionState.DISCONNECTED)
                                "Connect the virtual cable and wait for the emulator to report a boot mode."
                            else
                                "The cable is present, but the emulator has not confirmed Recovery or DFU. The service tools remain locked.",
                            Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall
                        )
                    }
                } else {
                    Text("The detected mode is confirmed by the emulator session model. Firmware restore remains unavailable until its backend is implemented.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("ENGINE", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    Text("QEMU / KBoot integration", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Close utility") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Back") }
        }
    )
}

@Composable
private fun UtilityToolRow(title: String, subtitle: String, enabled: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(
                if (enabled) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f))
            Text(subtitle, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(if (enabled) "READY" else "LOCKED", style = MaterialTheme.typography.labelSmall,
            color = if (enabled) Color(0xFF3B9D72) else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Bold)
    }
}
