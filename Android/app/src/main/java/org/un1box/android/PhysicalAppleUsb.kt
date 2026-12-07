package org.un1box.android

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager

/**
 * Read-only discovery of physically attached Apple USB devices.
 *
 * This deliberately does not use the QEMU usbmuxd socket or the guest's USB
 * controller. It only enumerates Android USB-host devices; it does not send
 * Recovery/DFU commands or claim that a device is jailbroken.
 */
internal data class PhysicalAppleUsbDevice(
    val deviceName: String,
    val vendorId: Int,
    val productId: Int,
    val deviceClass: Int,
    val interfaceCount: Int,
    val hasPermission: Boolean,
    val manufacturerName: String?,
    val productName: String?,
    val serialNumber: String?,
) {
    val vidPid: String get() = "%04X:%04X".format(vendorId, productId)
}

internal object PhysicalAppleUsb {
    const val APPLE_VENDOR_ID = 0x05AC
\n    internal fun isAppleVendor(vendorId: Int): Boolean = vendorId == APPLE_VENDOR_ID

    /** Lists actual USB-host devices attached to this Android phone. No guest/emulator devices. */
    fun scan(context: Context): List<PhysicalAppleUsbDevice> {
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        return manager.deviceList.values
            .filter { isAppleVendor(it.vendorId) }
            .map { device -> describe(manager, device) }
            .sortedWith(compareBy(PhysicalAppleUsbDevice::productId, PhysicalAppleUsbDevice::deviceName))
    }

    private fun describe(manager: UsbManager, device: UsbDevice): PhysicalAppleUsbDevice {
        val permitted = manager.hasPermission(device)
        val serial = if (permitted) runCatching { device.serialNumber }.getOrNull() else null
        return PhysicalAppleUsbDevice(
            deviceName = device.deviceName,
            vendorId = device.vendorId,
            productId = device.productId,
            deviceClass = device.deviceClass,
            interfaceCount = device.interfaceCount,
            hasPermission = permitted,
            manufacturerName = device.manufacturerName,
            productName = device.productName,
            serialNumber = serial,
        )
    }
}
