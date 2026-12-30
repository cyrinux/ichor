package name.levis.ichor.data

import androidx.annotation.StringRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import name.levis.ichor.R

/** The one-time purchase that unlocks Pro for good. */
const val PRO_LIFETIME_ID = "pro_lifetime"

/**
 * Cluster packs: three identical products, because Play lets a user own a non-consumable
 * only once. Each adds [CLUSTERS_PER_PACK] clusters; the buy button sells the next one not owned.
 */
const val CLUSTER_PACK_A_ID = "clusters_3_a"
const val CLUSTER_PACK_B_ID = "clusters_3_b"
const val CLUSTER_PACK_C_ID = "clusters_3_c"
const val CLUSTERS_PER_PACK = 3

val CLUSTER_PACK_IDS: List<String> = listOf(CLUSTER_PACK_A_ID, CLUSTER_PACK_B_ID, CLUSTER_PACK_C_ID)

/** The products bought once and kept (never consumed): the lifetime unlock and the packs. */
val NON_CONSUMABLE_IDS: Set<String> = setOf(PRO_LIFETIME_ID) + CLUSTER_PACK_IDS

/**
 * What the user may use. [extraClusters] adds to the free allowance (one Talos and one
 * Kubernetes cluster); [UNLIMITED] is every build without a paywall. [trialEndsAt] is set while
 * [pro] comes only from the Pro trial ([ProTrial]): the offers stay on and the Plus perks off.
 */
data class Access(val pro: Boolean, val extraClusters: Int, val trialEndsAt: Long? = null, val trialTier: Boolean = false) {
    /** Pro from the Pro trial only, not bought. */
    val trial: Boolean get() = trialEndsAt != null

    /**
     * Whether shells, node operations and upgrades ([ProFeature.ACTIONS]) may be used: with Pro,
     * and always for an install that never had the Pro trial ([trialTier] false: early users keep
     * the free tier they were promised). After the trial they are part of Pro.
     */
    val actions: Boolean get() = pro || !trialTier

    /** Pro bought (lifetime, Plus, an early buyer): not the trial. */
    val paid: Boolean get() = pro && !trial

    companion object {
        val UNLIMITED = Access(pro = true, extraClusters = Int.MAX_VALUE)
    }
}

/**
 * What Pro unlocks; [title] lists it on the Pro screen. A [perk] is one of the Ichor Plus perks
 * of the Play build, never offered by the open-source builds (see [perksAvailable]); the others
 * are gated only behind the paywall. A [demoOpen] feature stays open on the demo cluster without
 * Pro, so the demo can show it; it is locked on the user's own clusters.
 */
enum class ProFeature(@param:StringRes val title: Int, val perk: Boolean = false, val demoOpen: Boolean = false) {
    /** The Midnight and Gold launcher icons, in Settings → Appearance ([AppIcon]), and the backer badge in About. */
    ALTERNATE_ICONS(R.string.plus_perk_icons, perk = true),

    /** Acknowledge a repeating critical alert from the Wear OS watch (WearAckService). */
    WATCH_ACKNOWLEDGE(R.string.plus_perk_watch_ack, perk = true),

    /** The fleet view, cross-cluster search and insights. */
    FLEET(R.string.pro_feature_fleet),

    /** AI diagnosis and the on-device model. */
    AI(R.string.pro_feature_ai),

    /** Runbooks and their audit trail. */
    RUNBOOKS(R.string.pro_feature_runbooks),

    /** Editing the cluster's Git repository and GitOps sources. */
    REPO_EDIT(R.string.pro_feature_repo_edit),

    /** Network capture. */
    CAPTURE(R.string.pro_feature_capture),

    /** The Talos hypervisor's virtual machines: list, power, console, logs, screen, create, edit, remove. */
    TALOS_VMS(R.string.pro_feature_talos_vms, demoOpen = true),

    /**
     * Shells and consoles, node power and maintenance, upgrades: free for the installs that never
     * had the Pro trial, part of Pro after it ([Access.actions]).
     */
    ACTIONS(R.string.pro_feature_actions),
}

/**
 * The cluster pack the buy button sells: the first of [CLUSTER_PACK_IDS] not [owned] yet and
 * [onSale]; null once all are owned (or none is on sale).
 */
fun nextClusterPack(owned: Set<String>, onSale: Set<String>): String? =
    CLUSTER_PACK_IDS.firstOrNull { it !in owned && it in onSale }

/**
 * The features the Pro (or Plus) screen lists: without a [paywall] only today's Plus perks, as
 * the Plus screen did; with it, everything Pro unlocks, [ProFeature.ACTIONS] only for a
 * [trialTier] install (the others have them free).
 */
fun listedFeatures(paywall: Boolean, trialTier: Boolean = true): List<ProFeature> =
    ProFeature.entries.filter { (paywall || it.perk) && (trialTier || it != ProFeature.ACTIONS) }

/**
 * Whether the Plus perks ([ProFeature.perk]: icons, watch acknowledge, backer badge) are on. Only
 * a [plusBuild] (Play) offers them, whatever [access] says: the open-source builds' unlimited
 * access never includes them. Without a [paywall] they follow the subscription ([plusEntitled]);
 * with it, Pro (lifetime, Plus or an early buyer).
 */
fun perksAvailable(plusBuild: Boolean, paywall: Boolean, plusEntitled: Boolean, access: Access): Boolean =
    plusBuild && if (paywall) access.paid else plusEntitled

/**
 * The access the inputs give. Without a [paywall] (the open-source builds) everything is
 * unlimited, whatever was bought. [owned] may hold other ids:
 * only the lifetime unlock and the packs count. [trial] ([ProTrial]) gives Pro while it runs,
 * unless bought. [previewFree] ([FreePreview]) drops the early-buyer source only: it can take
 * access away, never give it.
 */
fun accessOf(
    paywall: Boolean,
    legacy: Boolean,
    plus: Boolean,
    owned: Set<String>,
    previewFree: Boolean = false,
    trial: ProTrialState = ProTrialState.None,
): Access {
    if (!paywall) return Access.UNLIMITED
    val paid = (legacy && !previewFree) || plus || PRO_LIFETIME_ID in owned
    val trialEndsAt = (trial as? ProTrialState.Active)?.endsAt?.takeUnless { paid }
    return Access(
        pro = paid || trialEndsAt != null,
        extraClusters = CLUSTERS_PER_PACK * CLUSTER_PACK_IDS.count { it in owned },
        trialEndsAt = trialEndsAt,
        trialTier = trial != ProTrialState.None,
    )
}

/**
 * The one source of truth for what the user may use. Without a [paywall] the inputs are never
 * read, so an open-source build never touches a store: they are lambdas for that reason.
 * [legacy]: an early buyer of the paid download ([LegacyAccess]); [plus]: the subscription;
 * [owned]: the non-consumables Play returned ([OwnedProducts]); [preview]: the hidden
 * "Preview as free user" switch ([FreePreview]), null when not offered; [onboarding]: the
 * one-time "Free vs Pro" page's mark ([ProOnboarding]), likewise; [trial]: the week of Pro
 * ([ProTrial]), likewise.
 */
class Entitlements(
    paywall: Boolean,
    legacy: () -> Boolean,
    plus: () -> StateFlow<Boolean>,
    owned: () -> StateFlow<Set<String>>,
    scope: CoroutineScope? = null,
    preview: () -> FreePreview? = { null },
    onboarding: () -> ProOnboarding? = { null },
    trial: () -> ProTrial? = { null },
) {
    /** An early buyer of the paid download: the Pro screen thanks them. Never without a paywall. */
    val earlyBuyer: Boolean = paywall && legacy()

    /** The "Preview as free user" switch: only behind the paywall. */
    val freePreview: FreePreview? = if (paywall) preview() else null

    /** The one-time "Free vs Pro" page's mark: only behind the paywall. */
    val proOnboarding: ProOnboarding? = if (paywall) onboarding() else null

    /** The week of Pro: only behind the paywall. */
    val proTrial: ProTrial? = if (paywall) trial() else null

    val access: StateFlow<Access> = if (!paywall) {
        MutableStateFlow(Access.UNLIMITED).asStateFlow()
    } else {
        val early = earlyBuyer
        val plusFlow = plus()
        val ownedFlow = owned()
        val previewFlow: StateFlow<Boolean> = freePreview?.on ?: MutableStateFlow(false)
        val trialFlow: StateFlow<ProTrialState> = proTrial?.state ?: MutableStateFlow(ProTrialState.None)
        val initial = accessOf(true, early, plusFlow.value, ownedFlow.value, previewFlow.value, trialFlow.value)
        val combined = combine(plusFlow, ownedFlow, previewFlow, trialFlow) { p, o, f, t -> accessOf(true, early, p, o, f, t) }
        val running = requireNotNull(scope) { "a paywall build needs a scope" }
        proTrial?.let { endTrialOnTime(running, it) }
        combined.stateIn(running, SharingStarted.Eagerly, initial)
    }

    /** Whether [feature] may be used now: [Access.actions] for [ProFeature.ACTIONS], Pro for the others. */
    fun allows(feature: ProFeature): Boolean = if (feature == ProFeature.ACTIONS) access.value.actions else access.value.pro

    /** Ends a running [trial] when its week is up, while the app runs (each start rereads the clock too). */
    private fun endTrialOnTime(scope: CoroutineScope, trial: ProTrial) {
        scope.launch {
            trial.state.collectLatest { state ->
                if (state is ProTrialState.Active) {
                    delay(trial.remainingMs() ?: return@collectLatest)
                    trial.refresh()
                }
            }
        }
    }
}
