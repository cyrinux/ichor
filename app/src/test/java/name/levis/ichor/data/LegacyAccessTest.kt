package name.levis.ichor.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyAccessTest {
    private val switchAt = 1_800_000_000_000L
    private val prefs = MemoryPrefs()

    private fun legacy(paywall: Boolean, installedAt: Long) =
        LegacyAccess(prefs, paywall = paywall, switchAt = switchAt, firstInstallTime = { installedAt })

    @Test
    fun anInstallBeforeTheSwitchWasAPurchase() {
        assertTrue(legacy(paywall = true, installedAt = switchAt - 1).isLegacy())
    }

    @Test
    fun anInstallFromTheSwitchOnIsNot() {
        assertFalse(legacy(paywall = true, installedAt = switchAt).isLegacy())
        assertFalse(legacy(paywall = true, installedAt = switchAt + 1).isLegacy())
    }

    @Test
    fun theFlagIsStickyAcrossAReinstall() {
        assertTrue(legacy(paywall = true, installedAt = switchAt - 1).isLegacy())
        // Restored from backup on a new phone: the new install time comes after the switch.
        assertTrue(legacy(paywall = true, installedAt = switchAt + 1).isLegacy())
    }

    @Test
    fun theInstallTimeIsReadOnlyWhileTheFlagIsUnset() {
        legacy(paywall = true, installedAt = switchAt - 1).isLegacy()
        val access = LegacyAccess(prefs, paywall = true, switchAt = switchAt, firstInstallTime = { error("read") })
        assertTrue(access.isLegacy())
    }

    @Test
    fun withoutThePaywallNothingIsDetectedNorWritten() {
        val access = LegacyAccess(prefs, paywall = false, switchAt = switchAt, firstInstallTime = { error("read") })
        assertFalse(access.isLegacy())
        assertFalse(legacy(paywall = true, installedAt = switchAt + 1).isLegacy())
    }
}
