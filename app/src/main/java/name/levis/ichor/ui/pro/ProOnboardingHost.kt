package name.levis.ichor.ui.pro

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import name.levis.ichor.BuildConfig
import name.levis.ichor.TalosApp
import kotlinx.coroutines.flow.MutableStateFlow
import name.levis.ichor.data.PlusState
import name.levis.ichor.data.ProOnboardingStep
import name.levis.ichor.data.StoreState
import name.levis.ichor.data.ProOnboardingVariant
import name.levis.ichor.data.proTrialEndShown
import name.levis.ichor.data.proOnboardingStep
import name.levis.ichor.model.isDemo

/**
 * The one-time "Free vs Pro" page of the Play build (see [proOnboardingStep] for when). The
 * navigation places it twice: always, with [canShow] false, so that the first look (no real
 * cluster yet: armed; one already, an update: seen) happens on the import screen too; and on the
 * overview, where the first cluster added lands, with [canShow] once "What's new" is settled.
 * The lock onboarding replaces the screens until the lock is on, so it always comes first; and
 * nothing shows while the app lock does. The first real cluster of a new install starts the
 * week of Pro ([name.levis.ichor.data.ProTrial]) and shows its page; once the week is over, the
 * same place shows, once, what stays free and what keeping Pro costs. Nothing at all without the
 * paywall.
 */
@Composable
fun ProOnboardingHost(canShow: Boolean) {
    if (!BuildConfig.PAYWALL) return
    val app = LocalContext.current.applicationContext as TalosApp
    val store = app.entitlements.proOnboarding ?: return
    val trialStore = app.entitlements.proTrial ?: return
    val mark by store.mark.collectAsStateWithLifecycle()
    val trial by trialStore.state.collectAsStateWithLifecycle()
    val endNoticeSeen by trialStore.endNoticeSeen.collectAsStateWithLifecycle()
    val access = rememberAccess()
    val previewing by (app.entitlements.freePreview?.on ?: remember { MutableStateFlow(false) }).collectAsStateWithLifecycle()
    val accessState by app.accessStore.state.collectAsStateWithLifecycle()
    val plusState by app.plusStore.state.collectAsStateWithLifecycle()
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val locked by app.appLock.locked.collectAsStateWithLifecycle()
    val hasRealCluster = config?.summary?.contexts.orEmpty().any { !it.isDemo }
    val step = proOnboardingStep(
        paywall = true,
        mark = mark,
        hasRealCluster = hasRealCluster,
        paid = access.paid,
        earlyBuyer = rememberEarlyBuyerShown(),
        trial = trial,
        previewing = previewing,
        billingSettled = accessState !is StoreState.Loading && plusState !is PlusState.Loading,
    )
    LaunchedEffect(step) { if (step == ProOnboardingStep.StartTrial) trialStore.start() else store.record(step) }
    if (!canShow || locked) return
    val openPro = LocalOpenPro.current
    val show = step as? ProOnboardingStep.Show
    when {
        show != null -> ProOnboardingPage(
            variant = show.variant,
            onContinue = store::seen,
            onSeePro = {
                store.seen()
                openPro()
            },
        )
        proTrialEndShown(paywall = true, trial = trial, endNoticeSeen = endNoticeSeen, paid = access.paid) -> ProOnboardingPage(
            variant = ProOnboardingVariant.TRIAL_ENDED,
            onContinue = trialStore::endNoticeSeen,
            onSeePro = {
                trialStore.endNoticeSeen()
                openPro()
            },
        )
    }
}
