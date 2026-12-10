package org.un1box.android

import org.junit.Assert.*
import org.junit.Test

class VirtualDeviceCapabilitiesTest {
    @Test fun touch3gAnd4gKeepNormalKbootWithoutClaimingUnsupportedModes() {
        for (board in listOf("n18ap", "n81ap")) {
            val capabilities = GuestBootCapabilityProfiles.forBoard(board)
            assertTrue("$board should retain its existing normal kboot path", capabilities.supports(GuestBootMode.NORMAL))
            assertFalse("$board must not advertise Recovery before backend support exists", capabilities.supports(GuestBootMode.RECOVERY))
            assertFalse("$board must not advertise DFU before backend support exists", capabilities.supports(GuestBootMode.DFU))
            assertTrue(capabilities.explanation.contains("kboot"))
        }
    }

    @Test fun unknownBoardsDoNotInheritIpodTouchCapabilities() {
        val capabilities = GuestBootCapabilityProfiles.forBoard("unknown")
        assertFalse(capabilities.supports(GuestBootMode.NORMAL))
        assertFalse(capabilities.supports(GuestBootMode.RECOVERY))
        assertFalse(capabilities.supports(GuestBootMode.DFU))
    }

    @Test fun computerUtilityRequiresBackendConfirmedRecoveryOrDfu() {
        val waiting = VirtualComputerSessionRules.resolve(
            GuestBootObservation(GuestBootMode.RECOVERY, backendConfirmed = false, usbAttached = true)
        )
        assertEquals(VirtualComputerSessionState.WAITING_FOR_DEVICE, waiting)
        assertFalse(VirtualComputerSessionRules.canOpenUtility(waiting))

        val normal = VirtualComputerSessionRules.resolve(
            GuestBootObservation(GuestBootMode.NORMAL, backendConfirmed = true, usbAttached = true)
        )
        assertEquals(VirtualComputerSessionState.WAITING_FOR_DEVICE, normal)
        assertFalse(VirtualComputerSessionRules.canOpenUtility(normal))

        val recovery = VirtualComputerSessionRules.resolve(
            GuestBootObservation(GuestBootMode.RECOVERY, backendConfirmed = true, usbAttached = true)
        )
        assertEquals(VirtualComputerSessionState.RECOVERY_CONNECTED, recovery)
        assertTrue(VirtualComputerSessionRules.canOpenUtility(recovery))

        val dfu = VirtualComputerSessionRules.resolve(
            GuestBootObservation(GuestBootMode.DFU, backendConfirmed = true, usbAttached = true)
        )
        assertEquals(VirtualComputerSessionState.DFU_CONNECTED, dfu)
        assertTrue(VirtualComputerSessionRules.canOpenUtility(dfu))

        val unplugged = VirtualComputerSessionRules.resolve(
            GuestBootObservation(GuestBootMode.RECOVERY, backendConfirmed = true, usbAttached = false)
        )
        assertEquals(VirtualComputerSessionState.DISCONNECTED, unplugged)
        assertFalse(VirtualComputerSessionRules.canOpenUtility(unplugged))
    }

    @Test fun virtualBatteryLevelIsClampedAndPlugStateMapsToRuntimeContract() {
        assertEquals(0, VirtualPowerRules.clampLevel(-10))
        assertEquals(0, VirtualPowerRules.clampLevel(0))
        assertEquals(64, VirtualPowerRules.clampLevel(64))
        assertEquals(100, VirtualPowerRules.clampLevel(140))
        assertEquals(1, VirtualPowerRules.chargingValue(true))
        assertEquals(2, VirtualPowerRules.chargingValue(false))
    }

    @Test fun chargerIsOnlyOfferedForTheTwoRequestedIpodTouchBoards() {
        assertTrue(VirtualPowerRules.supportsCharger("n18ap"))
        assertTrue(VirtualPowerRules.supportsCharger("n81ap"))
        assertFalse(VirtualPowerRules.supportsCharger("k48ap"))
        assertFalse(VirtualPowerRules.supportsCharger(null))
        assertTrue(VirtualPowerRules.supportsCharging("n18ap"))
        assertFalse("N81 currently has no modeled charger current", VirtualPowerRules.supportsCharging("n81ap"))
    }
}
