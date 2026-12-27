package name.levis.ichor.data

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProTrialTest {
    private val day = 24L * 60 * 60 * 1000
    private val start = 1_800_000_000_000L

    @Test
    fun theStateFollowsTheWeek() {
        assertEquals(ProTrialState.None, proTrialState(startedAt = null, seenAt = start))
        assertEquals(ProTrialState.Active(start + PRO_TRIAL_MS), proTrialState(start, start))
        assertEquals(ProTrialState.Active(start + PRO_TRIAL_MS), proTrialState(start, start + PRO_TRIAL_MS - 1))
        assertEquals(ProTrialState.Ended, proTrialState(start, start + PRO_TRIAL_MS))
    }

    @Test
    fun daysLeftRoundUpAndNeverReadZero() {
        val ends = start + PRO_TRIAL_MS
        assertEquals(7, proTrialDaysLeft(ends, start))
        assertEquals(7, proTrialDaysLeft(ends, start + 1))
        assertEquals(1, proTrialDaysLeft(ends, ends - 1))
        assertEquals(1, proTrialDaysLeft(ends, ends + day))
    }

    @Test
    fun itStartsOnceAndEndsAfterAWeek() {
        var now = start
        val prefs = MemoryPrefs()
        val trial = ProTrial(prefs) { now }
        assertEquals(ProTrialState.None, trial.state.value)
        trial.start()
        assertEquals(ProTrialState.Active(start + PRO_TRIAL_MS), trial.state.value)
        assertEquals(PRO_TRIAL_MS, trial.remainingMs())
        now = start + PRO_TRIAL_MS
        trial.refresh()
        assertEquals(ProTrialState.Ended, trial.state.value)
        assertNull(trial.remainingMs())
        trial.start()
        assertEquals(ProTrialState.Ended, trial.state.value)
    }

    @Test
    fun refreshIfDueEndsItOnlyOnceDue() {
        var now = start
        val trial = ProTrial(MemoryPrefs()) { now }
        trial.start()
        now = start + PRO_TRIAL_MS - 1
        trial.refreshIfDue()
        assertTrue(trial.state.value is ProTrialState.Active)
        now = start + PRO_TRIAL_MS
        trial.refreshIfDue()
        assertEquals(ProTrialState.Ended, trial.state.value)
    }

    @Test
    fun settingTheClockBackDoesNotReopenIt() {
        var now = start
        val prefs = MemoryPrefs()
        ProTrial(prefs) { now }.start()
        now = start + PRO_TRIAL_MS + day
        ProTrial(prefs) { now }
        now = start + day
        assertEquals(ProTrialState.Ended, ProTrial(prefs) { now }.state.value)
    }

    @Test
    fun theEndNoticeIsRemembered() {
        val prefs = MemoryPrefs()
        assertFalse(ProTrial(prefs).endNoticeSeen.value)
        ProTrial(prefs).endNoticeSeen()
        assertTrue(ProTrial(prefs).endNoticeSeen.value)
    }

    @Test
    fun aRunningTrialGivesProButKeepsTheOffers() {
        val active = ProTrialState.Active(start + PRO_TRIAL_MS)
        val access = accessOf(paywall = true, legacy = false, plus = false, owned = emptySet(), trial = active)
        assertTrue(access.pro)
        assertTrue(access.trial)
        assertFalse(access.paid)
        assertEquals(start + PRO_TRIAL_MS, access.trialEndsAt)
        assertFalse(perksAvailable(plusBuild = true, paywall = true, plusEntitled = false, access = access))
    }

    @Test
    fun buyingDuringTheTrialIsPaidPro() {
        val active = ProTrialState.Active(start + PRO_TRIAL_MS)
        val access = accessOf(paywall = true, legacy = false, plus = false, owned = setOf(PRO_LIFETIME_ID), trial = active)
        assertTrue(access.paid)
        assertNull(access.trialEndsAt)
    }

    @Test
    fun anEndedTrialIsTheFreeTierWithoutActions() {
        val access = accessOf(paywall = true, legacy = false, plus = false, owned = emptySet(), trial = ProTrialState.Ended)
        assertEquals(Access(pro = false, extraClusters = 0, trialTier = true), access)
        assertFalse(access.actions)
    }

    @Test
    fun withoutATrialActionsStayFree() {
        val access = accessOf(paywall = true, legacy = false, plus = false, owned = emptySet(), trial = ProTrialState.None)
        assertFalse(access.pro)
        assertTrue(access.actions)
        assertFalse(listedFeatures(paywall = true, trialTier = access.trialTier).contains(ProFeature.ACTIONS))
    }

    @Test
    fun buyingAfterTheTrialGivesActionsBack() {
        val access = accessOf(paywall = true, legacy = false, plus = true, owned = emptySet(), trial = ProTrialState.Ended)
        assertTrue(access.actions)
        assertTrue(listedFeatures(paywall = true, trialTier = access.trialTier).contains(ProFeature.ACTIONS))
    }

    @Test
    fun withoutThePaywallTheTrialIsNeverCreated() {
        val entitlements = Entitlements(
            paywall = false,
            legacy = { false },
            plus = { MutableStateFlow(false) },
            owned = { MutableStateFlow(emptySet()) },
            trial = { error("trial read") },
        )
        assertNull(entitlements.proTrial)
        assertEquals(Access.UNLIMITED, entitlements.access.value)
    }
}
