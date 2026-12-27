package name.levis.ichor.data

import androidx.annotation.StringRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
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
 * Kubernetes cluster); [UNLIMITED] is every build without a paywall.
 */
data class Access(val pro: Boolean, val extraClusters: Int) {
    companion object {
        val UNLIMITED = Access(pro = true, extraClusters = Int.MAX_VALUE)
    }
}

/**
 * What Pro unlocks; [title] lists it on the Pro screen. A [perk] is one of the Ichor Plus perks
 * of the Play build, never offered by the open-source builds (see [perksAvailable]); the others
 * are gated only behind the paywall.
 */
enum class ProFeature(@param:StringRes val title: Int, val perk: Boolean = false) {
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
}

/**
 * The cluster pack the buy button sells: the first of [CLUSTER_PACK_IDS] not [owned] yet and
 * [onSale]; null once all are owned (or none is on sale).
 */
fun nextClusterPack(owned: Set<String>, onSale: Set<String>): String? =
    CLUSTER_PACK_IDS.firstOrNull { it !in owned && it in onSale }

/**
 * The features the Pro (or Plus) screen lists: without a [paywall] only today's Plus perks, as
 * the Plus screen did; with it, everything Pro unlocks.
 */
fun listedFeatures(paywall: Boolean): List<ProFeature> = ProFeature.entries.filter { paywall || it.perk }

/**
 * Whether the Plus perks ([ProFeature.perk]: icons, watch acknowledge, backer badge) are on. Only
 * a [plusBuild] (Play) offers them, whatever [access] says: the open-source builds' unlimited
 * access never includes them. Without a [paywall] they follow the subscription ([plusEntitled]);
 * with it, Pro (lifetime, Plus or an early buyer).
 */
fun perksAvailable(plusBuild: Boolean, paywall: Boolean, plusEntitled: Boolean, access: Access): Boolean =
    plusBuild && if (paywall) access.pro else plusEntitled

/**
 * The access the inputs give. Without a [paywall] (the open-source builds) everything is
 * unlimited, whatever was bought. [owned] may hold other ids:
 * only the lifetime unlock and the packs count. [previewFree] ([FreePreview]) drops the
 * early-buyer source only: it can take access away, never give it.
 */
fun accessOf(paywall: Boolean, legacy: Boolean, plus: Boolean, owned: Set<String>, previewFree: Boolean = false): Access {
    if (!paywall) return Access.UNLIMITED
    return Access(
        pro = (legacy && !previewFree) || plus || PRO_LIFETIME_ID in owned,
        extraClusters = CLUSTERS_PER_PACK * CLUSTER_PACK_IDS.count { it in owned },
    )
}

/**
 * The one source of truth for what the user may use. Without a [paywall] the inputs are never
 * read, so an open-source build never touches a store: they are lambdas for that reason.
 * [legacy]: an early buyer of the paid download ([LegacyAccess]); [plus]: the subscription;
 * [owned]: the non-consumables Play returned ([OwnedProducts]); [preview]: the hidden
 * "Preview as free user" switch ([FreePreview]), null when not offered; [onboarding]: the
 * one-time "Free vs Pro" page's mark ([ProOnboarding]), likewise.
 */
class Entitlements(
    paywall: Boolean,
    legacy: () -> Boolean,
    plus: () -> StateFlow<Boolean>,
    owned: () -> StateFlow<Set<String>>,
    scope: CoroutineScope? = null,
    preview: () -> FreePreview? = { null },
    onboarding: () -> ProOnboarding? = { null },
) {
    /** An early buyer of the paid download: the Pro screen thanks them. Never without a paywall. */
    val earlyBuyer: Boolean = paywall && legacy()

    /** The "Preview as free user" switch: only behind the paywall. */
    val freePreview: FreePreview? = if (paywall) preview() else null

    /** The one-time "Free vs Pro" page's mark: only behind the paywall. */
    val proOnboarding: ProOnboarding? = if (paywall) onboarding() else null

    val access: StateFlow<Access> = if (!paywall) {
        MutableStateFlow(Access.UNLIMITED).asStateFlow()
    } else {
        val early = earlyBuyer
        val plusFlow = plus()
        val ownedFlow = owned()
        val previewFlow: StateFlow<Boolean> = freePreview?.on ?: MutableStateFlow(false)
        val initial = accessOf(true, early, plusFlow.value, ownedFlow.value, previewFlow.value)
        val combined = combine(plusFlow, ownedFlow, previewFlow) { p, o, f -> accessOf(true, early, p, o, f) }
        combined.stateIn(requireNotNull(scope) { "a paywall build needs a scope" }, SharingStarted.Eagerly, initial)
    }

    /** Whether [feature] may be used now. Every feature is Pro's: the argument names the gate at the call site. */
    @Suppress("UNUSED_PARAMETER")
    fun allows(feature: ProFeature): Boolean = access.value.pro
}
