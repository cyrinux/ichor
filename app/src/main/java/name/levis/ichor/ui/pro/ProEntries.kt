package name.levis.ichor.ui.pro

import name.levis.ichor.data.Access
import name.levis.ichor.data.ProFeature
import name.levis.ichor.model.AllowanceSlots
import name.levis.ichor.model.KubeHomeAction
import name.levis.ichor.model.OverviewAction
import name.levis.ichor.ui.nav.Routes

/** Where the Pro screen opens: a section of it, by the key its route carries. */
enum class ProAnchor(val key: String) {
    /** The cluster pack, from a cluster-allowance hint. */
    PACKS("packs"),
    ;

    companion object {
        /** The anchor a route's `section` names; null (the top) for an empty or unknown one. */
        fun of(key: String?): ProAnchor? = entries.firstOrNull { it.key == key }
    }
}

/**
 * Whether the app offers Pro now (the "Go Pro" entries, the allowance hint): only behind the
 * [paywall] (the Play build), and only until the user has bought Pro (the trial still offers it). Never in the open-source builds,
 * whose access is [Access.UNLIMITED].
 */
fun offersPro(paywall: Boolean, access: Access): Boolean = paywall && !access.paid

/** What the Settings entry says about the user: free, the week of Pro, Pro, or Pro as an early buyer. */
enum class ProStanding { FREE, TRIAL, PRO, EARLY_BUYER }

fun proStanding(access: Access, earlyBuyer: Boolean): ProStanding = when {
    !access.pro -> ProStanding.FREE
    access.trial -> ProStanding.TRIAL
    earlyBuyer -> ProStanding.EARLY_BUYER
    else -> ProStanding.PRO
}

/** How few free cluster slots left make the cluster list say "n of m clusters · Add more". */
const val ALLOWANCE_NEAR_SLOTS = 1

/**
 * Whether the cluster list shows the allowance hint: for a free user with at least one cluster
 * counted ([slots]), once a cluster is [locked] or at most [ALLOWANCE_NEAR_SLOTS] slot is left.
 */
fun allowanceHintShown(slots: AllowanceSlots, access: Access, locked: Int): Boolean =
    !access.pro && slots.used > 0 && (locked > 0 || slots.allowed - slots.used <= ALLOWANCE_NEAR_SLOTS)

/** The Pro feature an overview action opens: the search across clusters; null for the others. */
fun OverviewAction.proFeature(): ProFeature? = if (this == OverviewAction.SEARCH) proFeatureOf(Routes.SEARCH) else null

/** The Pro feature a Kubernetes home action opens: the search across clusters; null for the others. */
fun KubeHomeAction.proFeature(): ProFeature? = if (this == KubeHomeAction.SEARCH) proFeatureOf(Routes.SEARCH) else null
