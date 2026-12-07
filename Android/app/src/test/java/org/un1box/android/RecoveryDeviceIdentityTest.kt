package org.un1box.android

import org.junit.Assert.*
import org.junit.Test

class RecoveryDeviceIdentityTest {
    private val n81Recovery = """
        MODE: Recovery
        CPID: 0x8930
        PRODUCT: iPod4,1
        PID: 0x1281
    """.trimIndent()

    @Test fun identifiesOnlyTheExpectedN81RecoveryIdentity() {
        val identity = identifyN81RecoveryDevice("n81ap", "10B500", n81Recovery)
        assertNotNull(identity)
        assertEquals("iPod touch 4G", identity!!.model)
        assertEquals("iOS 6.1.6", identity.firmware)
        assertEquals("0x8930", identity.cpid)
        assertEquals("iPod4,1", identity.product)
        assertEquals("0x1281", identity.pid)
        assertEquals("Recovery", identity.mode)
        assertTrue(identity.diagnosticOnly)
    }

    @Test fun rejectsWrongBoardBuildModeOrUsbIdentity() {
        assertNull(identifyN81RecoveryDevice("n81ap", "10B329", n81Recovery))
        assertNull(identifyN81RecoveryDevice("k48ap", "9B206", n81Recovery))
        assertNull(identifyN81RecoveryDevice("n81ap", "10B500", n81Recovery.replace("0x8930", "0x8940")))
        assertNull(identifyN81RecoveryDevice("n81ap", "10B500", n81Recovery.replace("iPod4,1", "iPad1,1")))
        assertNull(identifyN81RecoveryDevice("n81ap", "10B500", n81Recovery.replace("0x1281", "0x1227")))
        assertNull(identifyN81RecoveryDevice("n81ap", "10B500", n81Recovery.replace("Recovery", "DFU")))
    }

    @Test fun n81KeepsNormalKbootAndCannotLaunchRecoveryOrDfu() {
        assertFalse(BootModePolicy.supportsRecovery("n81ap", "10B500"))
        assertFalse(BootModePolicy.supportsDfu("n81ap", "10B500"))
        assertTrue(BootModePolicy.isN81RecoveryDiagnostic("n81ap", "10B500"))
        assertTrue(BootModePolicy.supportsRecovery("k48ap", "9B206"))
        assertTrue(BootModePolicy.supportsDfu("n72ap", "7E18"))
    }

    @Test fun anIdentityWithoutRecoveryModeIsNotReportedAsRecovery() {
        assertNull(identifyN81RecoveryDevice("n81ap", "10B500", n81Recovery.replace("MODE: Recovery", "MODE: Normal")))
    }
}

    private val n18Recovery = """
        MODE: Recovery
        CPID: 0x8922
        PRODUCT: iPod3,1
        PID: 0x1281
    """.trimIndent()

    @Test fun identifiesOnlyTheExpectedN18RecoveryIdentity() {
        val identity = identifyN18RecoveryDevice("n18ap", "9B206", n18Recovery)
        assertNotNull(identity)
        assertEquals("iPod touch 3G", identity!!.model)
        assertEquals("iOS 5.1.1", identity.firmware)
        assertEquals("0x8922", identity.cpid)
        assertEquals("iPod3,1", identity.product)
        assertEquals("0x1281", identity.pid)
        assertEquals("Recovery", identity.mode)
        assertTrue(identity.diagnosticOnly)
    }

    @Test fun rejectsWrongN18BoardBuildOrUsbIdentity() {
        assertNull(identifyN18RecoveryDevice("n18ap", "9B206A", n18Recovery))
        assertNull(identifyN18RecoveryDevice("n81ap", "10B500", n18Recovery))
        assertNull(identifyN18RecoveryDevice("n18ap", "9B206", n18Recovery.replace("0x8922", "0x8930")))
        assertNull(identifyN18RecoveryDevice("n18ap", "9B206", n18Recovery.replace("iPod3,1", "iPod4,1")))
        assertNull(identifyN18RecoveryDevice("n18ap", "9B206", n18Recovery.replace("0x1281", "0x1227")))
        assertNull(identifyN18RecoveryDevice("n18ap", "9B206", n18Recovery.replace("Recovery", "DFU")))
    }

    @Test fun n18DiagnosticKeepsNormalKbootAndDoesNotEnableRecoveryOrDfu() {
        assertTrue(BootModePolicy.isN18RecoveryDiagnostic("n18ap", "9B206"))
        assertFalse(BootModePolicy.supportsRecovery("n18ap", "9B206"))
        assertFalse(BootModePolicy.supportsDfu("n18ap", "9B206"))
        assertTrue(BootModePolicy.supportsRecovery("n72ap", "7E18"))
        assertTrue(BootModePolicy.supportsDfu("n72ap", "7E18"))
    }
