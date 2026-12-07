package org.un1box.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhysicalAppleUsbTest {
    @Test fun acceptsAppleVendorIdOnly() {
        assertTrue(PhysicalAppleUsb.isAppleVendor(0x05AC))
        assertFalse(PhysicalAppleUsb.isAppleVendor(0x18D1))
        assertFalse(PhysicalAppleUsb.isAppleVendor(0x0000))
    }
}
