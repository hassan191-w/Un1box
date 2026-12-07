package org.un1box.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CydiaInstallRouteTest {
    @Test fun ipodTouch3gAnd4gUseNormalKboot() {
        val targets = listOf(
            CydiaInstallRoute.resolve("n81ap", "10B500", "iPod4,1"),
            CydiaInstallRoute.resolve("n81ap", "10B329", "iPod4,1"),
            CydiaInstallRoute.resolve("n18ap", "9B206", "iPod3,1"),
        )
        assertEquals(
            listOf(
                CydiaInstallTransport.NORMAL_KBOOT,
                CydiaInstallTransport.NORMAL_KBOOT,
                CydiaInstallTransport.NORMAL_KBOOT,
            ),
            targets.map { it?.transport },
        )
        assertEquals("iOS 6.1.6", targets[0]?.firmware)
        assertEquals("iOS 6.1.3", targets[1]?.firmware)
        assertEquals("iOS 5.1.1", targets[2]?.firmware)
    }

    @Test fun ipad1AndIpodTouch2gUseRecovery() {
        val targets = listOf(
            CydiaInstallRoute.resolve("k48ap", "9B206", "iPad1,1"),
            CydiaInstallRoute.resolve("n72ap", "7E18", "iPod2,1"),
            CydiaInstallRoute.resolve("n72ap", "8C148", "iPod2,1"),
        )
        assertEquals(
            listOf(
                CydiaInstallTransport.RECOVERY,
                CydiaInstallTransport.RECOVERY,
                CydiaInstallTransport.RECOVERY,
            ),
            targets.map { it?.transport },
        )
        assertEquals("iOS 3.1.3", targets[1]?.firmware)
        assertEquals("iOS 4.2.1", targets[2]?.firmware)
    }

    @Test fun rejectsUnknownOrMismatchedDeviceFirmwarePairs() {
        assertNull(CydiaInstallRoute.resolve("n81ap", "9B206", "iPod4,1"))
        assertNull(CydiaInstallRoute.resolve("n18ap", "9B206", "iPad1,1"))
        assertNull(CydiaInstallRoute.resolve("k48ap", "9B206", "iPod2,1"))
        assertNull(CydiaInstallRoute.resolve("n72ap", "5F138", "iPod2,1"))
        assertNull(CydiaInstallRoute.resolve(null, "9B206", "iPad1,1"))
    }
}
