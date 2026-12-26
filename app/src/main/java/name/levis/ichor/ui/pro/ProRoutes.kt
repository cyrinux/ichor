package name.levis.ichor.ui.pro

import name.levis.ichor.data.Access
import name.levis.ichor.data.ProFeature
import name.levis.ichor.ui.nav.Routes

/**
 * The Pro feature a screen belongs to, by its route pattern; null for the screens that are free
 * in every build (views, logs, shells, alerts, node operations, upgrades, try mode, import, demo).
 */
fun proFeatureOf(route: String): ProFeature? = when (route) {
    Routes.FLEET, Routes.SEARCH, Routes.INSIGHTS -> ProFeature.FLEET
    Routes.DIAGNOSIS -> ProFeature.AI
    Routes.RUNBOOKS, Routes.RUNBOOK_PLAN, Routes.RUNBOOK_RUN, Routes.AUDIT -> ProFeature.RUNBOOKS
    Routes.REPO_EDIT, Routes.GITOPS_EDIT -> ProFeature.REPO_EDIT
    Routes.CAPTURE, Routes.CAPTURES, Routes.CAPTURE_FILE -> ProFeature.CAPTURE
    else -> null
}

/** Whether [feature] is locked for [access]: never without the paywall ([Access.UNLIMITED] is Pro). */
fun isLocked(feature: ProFeature?, access: Access): Boolean = feature != null && !access.pro
