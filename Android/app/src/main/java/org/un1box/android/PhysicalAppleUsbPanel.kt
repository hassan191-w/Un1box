package org.un1box.android

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Physical USB status for the Jailbreak tab.
 *
 * Android's USB host API only discovers and grants access to the attached device.
 * This panel intentionally does not send bootrom, DFU, Recovery, or jailbreak commands.
 */
@Composable
internal fun PhysicalAppleUsbPanel() {
    val context = LocalContext.current
    val manager = remember {
        context.getSystemService(Context.USB_SERVICE) as? UsbManager
    }
    var devices by remember { mutableStateOf(PhysicalAppleUsb.scan(context)) }
    var permissionMessage by remember { mutableStateOf("") }
    val permissionAction = remember(context) { "${context.packageName}.PHYSICAL_APPLE_USB_PERMISSION" }

    fun refresh() {
        devices = PhysicalAppleUsb.scan(context)
    }

    DisposableEffect(context, permissionAction) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiveContext: Context, intent: Intent) {
                when (intent.action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                        permissionMessage = "Apple USB device connected. Check the device below."
                        refresh()
                    }
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        permissionMessage = "USB device disconnected."
                        refresh()
                    }
                    permissionAction -> {
                        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        permissionMessage = if (granted) {
                            "USB access granted. Device is detected; its iOS mode is not yet verified."
                        } else {
                            "USB access was not granted."
                        }
                        refresh()
                    }
                }
            }
        }
        val filter = IntentFilter(permissionAction).apply {\n            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)\n            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)\n        }
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Physical Apple USB", style = MaterialTheme.typography.titleSmall)
                Button(onClick = ::refresh) { Text("Scan") }
            }
            if (devices.isEmpty()) {
                Text(
                    "No Apple USB device detected. Connect a real iPhone, iPod or iPad using a data cable and USB OTG adapter.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                devices.forEach { device ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(device.productName ?: device.manufacturerName ?: "Apple device",
                            style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${device.vidPid} · ${device.interfaceCount} USB interfaces · " +
                                if (device.hasPermission) "USB permission granted" else "USB permission needed",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!device.hasPermission && manager != null) {
                            Button(onClick = {
                                val pending = PendingIntent.getBroadcast(
                                    context,
                                    device.vendorId shl 16 or device.productId,
                                    Intent(permissionAction).setPackage(context.packageName),
                                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                                )
                                val actual = manager.deviceList[device.deviceName]
                                if (actual == null) {
                                    permissionMessage = "Device disconnected. Scan again."
                                    refresh()
                                } else {
                                    manager.requestPermission(actual, pending)
                                }
                            }) { Text("Allow USB access") }
                        }
                    }
                }
            }
            if (permissionMessage.isNotEmpty()) {
                Text(permissionMessage, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
