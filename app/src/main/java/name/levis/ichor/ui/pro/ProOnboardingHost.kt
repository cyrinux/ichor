package name.levis.ichor.ui.pro

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import name.levis.ichor.BuildConfig
import name.levis.ichor.TalosApp
import name.levis.ichor.data.ProOnboardingStep
import name.levis.ichor.data.proOnboardingStep
import name.levis.ichor.model.isDemo

/**
 * The one-time "Free vs Pro" page of the Play build (see [proOnboardingStep] for when). The
 * navigation places it twice: always, with [canShow] false, so that the first look (no real
 * cluster yet: armed; one already, an update: seen) happens on the import screen too; and on the
 * overview, where the first cluster added lands, with [canShow] once "What's new" is settled.
 * The lock onboarding replaces the screens until the lock is on, so it always comes first; and
 * nothing shows while the app lock does. Nothing at all without the paywall.
 */
@Composable
fun ProOnboardingHost(canShow: Boolean) {
    if (!BuildConfig.PAYWALL) return
    val app = LocalContext.current.applicationContext as TalosApp
    val store = app.entitlements.proOnboarding ?: return
    val mark by store.mark.collectAsStateWithLifecycle()
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val locked by app.appLock.locked.collectAsStateWithLifecycle()
    val hasRealCluster = config?.summary?.contexts.orEmpty().any { !it.isDemo }
    val step = proOnboardingStep(
        paywall = true,
        mark = mark,
        hasRealCluster = hasRealCluster,
        pro = rememberAccess().pro,
        earlyBuyer = rememberEarlyBuyerShown(),
    )
    LaunchedEffect(step) { store.record(step) }
    val show = step as? ProOnboardingStep.Show ?: return
    if (!canShow || locked) return
    val openPro = LocalOpenPro.current
    ProOnboardingPage(
        variant = show.variant,
        onContinue = store::seen,
        onSeePro = {
            store.seen()
            openPro()
        },
    )
}
