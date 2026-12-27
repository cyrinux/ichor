package name.levis.ichor.data

import name.levis.ichor.data.ProOnboardingMark.ARMED
import name.levis.ichor.data.ProOnboardingMark.SEEN
import name.levis.ichor.data.ProOnboardingMark.UNSET
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProOnboardingTest {
    private fun step(
        mark: ProOnboardingMark,
        hasRealCluster: Boolean,
        pro: Boolean = false,
        earlyBuyer: Boolean = false,
        paywall: Boolean = true,
        trial: ProTrialState = ProTrialState.Ended,
    ) = proOnboardingStep(paywall, mark, hasRealCluster, pro, earlyBuyer, trial)

    @Test
    fun withoutThePaywallNeverAnything() {
        ProOnboardingMark.entries.forEach { mark ->
            listOf(true, false).forEach { real ->
                listOf(true, false).forEach { early ->
                    assertEquals(ProOnboardingStep.Idle, step(mark, real, pro = true, earlyBuyer = early, paywall = false))
                }
            }
        }
    }

    @Test
    fun anUpdateWithClustersNeverShowsIt() {
        assertEquals(ProOnboardingStep.MarkSeen, step(UNSET, hasRealCluster = true))
        assertEquals(ProOnboardingStep.MarkSeen, step(UNSET, hasRealCluster = true, earlyBuyer = true, pro = true))
    }

    @Test
    fun noRealClusterYetArmsIt() {
        assertEquals(ProOnboardingStep.Arm, step(UNSET, hasRealCluster = false))
        assertEquals(ProOnboardingStep.Idle, step(ARMED, hasRealCluster = false))
    }

    @Test
    fun theFirstRealClusterOfANewInstallStartsTheTrial() {
        assertEquals(ProOnboardingStep.StartTrial, step(ARMED, hasRealCluster = true, trial = ProTrialState.None))
    }

    @Test
    fun aRunningTrialShowsItsPage() {
        val active = ProTrialState.Active(endsAt = 1L)
        assertEquals(ProOnboardingStep.Show(ProOnboardingVariant.TRIAL), step(ARMED, hasRealCluster = true, trial = active))
        assertEquals(ProOnboardingStep.Idle, step(ARMED, hasRealCluster = false, trial = active))
    }

    @Test
    fun aTrialThatRanAlreadyShowsTheFreeTier() {
        assertEquals(ProOnboardingStep.Show(ProOnboardingVariant.FREE), step(ARMED, hasRealCluster = true))
    }

    @Test
    fun boughtProNeverStartsTheTrial() {
        assertEquals(ProOnboardingStep.MarkSeen, step(ARMED, hasRealCluster = true, pro = true, trial = ProTrialState.None))
    }

    @Test
    fun theTrialEndPageShowsOnceAfterTheWeek() {
        assertEquals(true, proTrialEndShown(paywall = true, trial = ProTrialState.Ended, endNoticeSeen = false, paid = false))
        assertEquals(false, proTrialEndShown(paywall = true, trial = ProTrialState.Ended, endNoticeSeen = true, paid = false))
        assertEquals(false, proTrialEndShown(paywall = true, trial = ProTrialState.Ended, endNoticeSeen = false, paid = true))
        assertEquals(false, proTrialEndShown(paywall = true, trial = ProTrialState.Active(1L), endNoticeSeen = false, paid = false))
        assertEquals(false, proTrialEndShown(paywall = true, trial = ProTrialState.None, endNoticeSeen = false, paid = false))
        assertEquals(false, proTrialEndShown(paywall = false, trial = ProTrialState.Ended, endNoticeSeen = false, paid = false))
    }

    @Test
    fun anEarlyBuyerIsThanked() {
        assertEquals(ProOnboardingStep.Show(ProOnboardingVariant.THANKS), step(ARMED, hasRealCluster = true, pro = true, earlyBuyer = true))
    }

    @Test
    fun proAlreadyIsMarkedSeenWithoutShowing() {
        assertEquals(ProOnboardingStep.MarkSeen, step(ARMED, hasRealCluster = true, pro = true))
    }

    @Test
    fun seenNeverShowsAgain() {
        assertEquals(ProOnboardingStep.Idle, step(SEEN, hasRealCluster = true))
        assertEquals(ProOnboardingStep.Idle, step(SEEN, hasRealCluster = true, earlyBuyer = true, pro = true))
    }

    @Test
    fun aDemoOnlyStartArmsThenTheFirstRealClusterShowsOnce() {
        val store = ProOnboarding(MemoryPrefs())
        store.record(step(store.mark.value, hasRealCluster = false))
        assertEquals(ARMED, store.mark.value)
        assertEquals(ProOnboardingStep.Show(ProOnboardingVariant.FREE), step(store.mark.value, hasRealCluster = true))
        store.seen()
        assertEquals(ProOnboardingStep.Idle, step(store.mark.value, hasRealCluster = true))
    }

    @Test
    fun theMarkSurvivesARestart() {
        val prefs = MemoryPrefs()
        ProOnboarding(prefs).seen()
        assertEquals(SEEN, ProOnboarding(prefs).mark.value)
        assertEquals(UNSET, ProOnboarding(MemoryPrefs()).mark.value)
    }

    @Test
    fun previewRearmsItForAnotherLook() {
        val store = ProOnboarding(MemoryPrefs())
        store.seen()
        store.arm()
        // While previewing, the early-buyer source is ignored: the free page shows again.
        assertEquals(ProOnboardingStep.Show(ProOnboardingVariant.FREE), step(store.mark.value, hasRealCluster = true, earlyBuyer = false))
        assertEquals(ProOnboardingStep.Show(ProOnboardingVariant.THANKS), step(store.mark.value, hasRealCluster = true, pro = true, earlyBuyer = true))
    }

    @Test
    fun withoutThePaywallTheMarkIsNeverCreated() {
        val entitlements = Entitlements(
            paywall = false,
            legacy = { false },
            plus = { MutableStateFlow(false) },
            owned = { MutableStateFlow(emptySet()) },
            onboarding = { error("onboarding read") },
        )
        assertNull(entitlements.proOnboarding)
    }
}
