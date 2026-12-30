package name.levis.ichor.ui.pro

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import name.levis.ichor.BuildConfig
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.data.Access
import name.levis.ichor.data.ProFeature
import name.levis.ichor.data.perksAvailable
import name.levis.ichor.data.proTrialDaysLeft
import name.levis.ichor.model.lockedContexts

/** Opens the Pro screen, from wherever a locked feature or cluster is offered. Provided by the navigation. */
val LocalOpenPro = staticCompositionLocalOf<() -> Unit> { {} }

/** Opens the Pro screen at a section of it (the cluster pack, from the allowance hint). Provided by the navigation. */
val LocalOpenProAt = staticCompositionLocalOf<(ProAnchor) -> Unit> { {} }

/** What the user may use now: [Access.UNLIMITED] in every build without the paywall. */
@Composable
fun rememberAccess(): Access {
    if (!BuildConfig.PAYWALL) return Access.UNLIMITED
    val app = LocalContext.current.applicationContext as TalosApp
    val access by app.entitlements.access.collectAsStateWithLifecycle()
    return access
}

/** Whether the Ichor Plus perks are on (Play build only, see [perksAvailable]). */
@Composable
fun rememberPerksOn(): Boolean {
    if (!BuildConfig.PLUS) return false
    val app = LocalContext.current.applicationContext as TalosApp
    val entitled by app.plusStore.entitled.collectAsStateWithLifecycle()
    return perksAvailable(plusBuild = true, paywall = BuildConfig.PAYWALL, plusEntitled = entitled, access = rememberAccess())
}

/** The names of the stored contexts the allowance locks: none without the paywall. */
@Composable
fun rememberLockedContexts(): Set<String> {
    if (!BuildConfig.PAYWALL) return emptySet()
    val app = LocalContext.current.applicationContext as TalosApp
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val access = rememberAccess()
    return config?.summary?.contexts?.let { lockedContexts(it, access) }.orEmpty()
}

/**
 * Whether [feature] is locked now, on the cluster of the screen: the stored [context] a route
 * names, else the active one (the demo opens [ProFeature.demoOpen] ones).
 */
@Composable
fun rememberLocked(feature: ProFeature, context: String? = null): Boolean {
    if (!BuildConfig.PAYWALL) return false
    return isLocked(feature, rememberAccess(), demo = feature.demoOpen && rememberIsDemo(context))
}

/** Whether [context] (the active cluster when null) is the demo. */
@Composable
private fun rememberIsDemo(context: String?): Boolean {
    val app = LocalContext.current.applicationContext as TalosApp
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val stored = config ?: return false
    return screenIsDemo(stored.summary.contexts, stored.activeContext, context)
}

/**
 * Whole days left of the week of Pro ([Access.trialEndsAt]), at least 1; 0 when not in it. The
 * trial's own state flips the access when the week ends.
 */
fun trialDaysLeft(access: Access): Int =
    access.trialEndsAt?.let { proTrialDaysLeft(it, System.currentTimeMillis()) } ?: 0

/** Whether the app offers Pro now ([offersPro]): the Play build, until the user has Pro. */
@Composable
fun rememberOffersPro(): Boolean = offersPro(BuildConfig.PAYWALL, rememberAccess())

/**
 * [content] (an icon, an icon button) with a small lock on its corner while [feature] is
 * locked; as it is otherwise, so a build without the paywall draws exactly what it did.
 */
@Composable
fun ProBadged(feature: ProFeature?, content: @Composable () -> Unit) {
    LockBadged(feature != null && rememberLocked(feature), content)
}

/** [content] with a small lock on its corner when [locked] (a locked cluster's logo); as it is otherwise. */
@Composable
fun LockBadged(locked: Boolean, content: @Composable () -> Unit) {
    if (!locked) {
        content()
        return
    }
    BadgedBox(badge = {
        Icon(
            Icons.Outlined.Lock,
            contentDescription = stringResource(R.string.pro_locked),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(12.dp),
        )
    }) { content() }
}

/** A small lock beside an entry point of a locked [feature]; nothing once it is unlocked. */
@Composable
fun ProLockBadge(feature: ProFeature, modifier: Modifier = Modifier) {
    if (rememberLocked(feature)) LockIcon(modifier)
}

/** The lock a locked cluster or feature shows. */
@Composable
fun LockIcon(modifier: Modifier = Modifier) {
    Icon(
        Icons.Outlined.Lock,
        contentDescription = stringResource(R.string.pro_locked),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 4.dp).size(16.dp),
    )
}
