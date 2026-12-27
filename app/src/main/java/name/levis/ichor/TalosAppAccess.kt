package name.levis.ichor

import android.content.Context
import name.levis.ichor.data.Access
import name.levis.ichor.data.ProTrialState
import name.levis.ichor.data.SupportPrompt
import name.levis.ichor.data.perksAvailable
import name.levis.ichor.data.supportPolicy
import name.levis.ichor.model.ConfigSummary
import name.levis.ichor.model.lockedContexts

/**
 * Whether the Ichor Plus perks are on (icons, watch acknowledge, backer badge): only in the Play
 * build, see [perksAvailable]. The open-source builds never read a store here.
 */
fun TalosApp.perksOn(): Boolean =
    BuildConfig.PLUS && perksAvailable(BuildConfig.PLUS, BuildConfig.PAYWALL, plusStore.entitled.value, currentAccess())

/**
 * What the user may use now; [Access.UNLIMITED] without the paywall, without reading anything.
 * A Pro trial past its week counts as over right away, even before the access flow catches up
 * (background work reads this off the main thread).
 */
fun TalosApp.currentAccess(): Access {
    if (!BuildConfig.PAYWALL) return Access.UNLIMITED
    val access = entitlements.access.value
    val trial = entitlements.proTrial ?: return access
    trial.refreshIfDue()
    return if (access.trial && trial.state.value !is ProTrialState.Active) access.copy(pro = false, trialEndsAt = null) else access
}

/**
 * The contexts of [summary] the user's allowance locks (see [lockedContexts]). Without the
 * paywall none, and nothing is read: the open-source builds never lock a cluster.
 */
fun TalosApp.lockedContextNames(summary: ConfigSummary? = configRepository.config.value?.summary): Set<String> {
    if (!BuildConfig.PAYWALL || summary == null) return emptySet()
    return lockedContexts(summary.contexts, currentAccess())
}

/** The fingerprints of the locked contexts of [summary]: the background checks skip them. */
fun TalosApp.lockedFingerprints(summary: ConfigSummary?): Set<String> {
    val locked = lockedContextNames(summary)
    if (locked.isEmpty()) return emptySet()
    return summary?.contexts.orEmpty().filter { it.name in locked }.map { it.fingerprint }.filter { it.isNotBlank() }.toSet()
}

/** [summary] without its locked contexts: what the widgets and the fleet show. */
fun TalosApp.unlockedSummary(summary: ConfigSummary?): ConfigSummary? {
    val locked = lockedContextNames(summary)
    if (summary == null || locked.isEmpty()) return summary
    return summary.copy(contexts = summary.contexts.filterNot { it.name in locked })
}

/** The overview's support card: the open-source builds' timing, or the Pro offer behind the paywall. */
fun createSupportPrompt(app: TalosApp): SupportPrompt = SupportPrompt(
    app.getSharedPreferences("ichor-support", Context.MODE_PRIVATE),
    policy = supportPolicy(BuildConfig.PAYWALL),
    pro = { app.entitlements.access.value.pro },
)
