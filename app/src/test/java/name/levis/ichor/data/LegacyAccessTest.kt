package name.levis.ichor.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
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
    fun theSwitchIsTheTwentyEighthOfDecember2026Utc() {
        assertEquals(java.time.Instant.parse("2026-12-28T00:00:00Z").toEpochMilli(), FREE_SWITCH_AT)
    }

    @Test
    fun withTheRealSwitchAPaidInstallIsAnEarlyBuyerAndAFreshOneIsNot() {
        val paid = java.time.Instant.parse("2026-12-27T10:00:00Z").toEpochMilli()
        val fresh = java.time.Instant.parse("2027-01-10T10:00:00Z").toEpochMilli()
        val early = Entitlements(true, { LegacyAccess(MemoryPrefs(), paywall = true) { paid }.isLegacy() }, { MutableStateFlow(false) }, { MutableStateFlow(emptySet()) }, TestScope())
        val free = Entitlements(true, { LegacyAccess(MemoryPrefs(), paywall = true) { fresh }.isLegacy() }, { MutableStateFlow(false) }, { MutableStateFlow(emptySet()) }, TestScope())
        assertTrue(early.earlyBuyer)
        assertEquals(Access(pro = true, extraClusters = 0), early.access.value)
        assertFalse(free.earlyBuyer)
        assertEquals(Access(pro = false, extraClusters = 0), free.access.value)
    }

    @Test
    fun withoutThePaywallNothingIsDetectedNorWritten() {
        val access = LegacyAccess(prefs, paywall = false, switchAt = switchAt, firstInstallTime = { error("read") })
        assertFalse(access.isLegacy())
        assertFalse(legacy(paywall = true, installedAt = switchAt + 1).isLegacy())
    }
}
