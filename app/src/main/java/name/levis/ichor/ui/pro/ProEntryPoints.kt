package name.levis.ichor.ui.pro

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import name.levis.ichor.BuildConfig
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.model.allowanceSlots
import name.levis.ichor.model.lockedContexts
import name.levis.ichor.ui.design.IchorListItem
import name.levis.ichor.ui.design.IchorTextButton

/**
 * "Go Pro" at the end of a menu (the overview's ⋮, the cluster menu): closes the menu
 * ([onDismiss]) and opens the Pro screen. Only while the app offers Pro ([rememberOffersPro]).
 */
@Composable
fun GoProMenuItem(onDismiss: () -> Unit, divider: Boolean = true) {
    if (!rememberOffersPro()) return
    val openPro = LocalOpenPro.current
    if (divider) HorizontalDivider()
    DropdownMenuItem(
        text = { Text(stringResource(R.string.pro_go)) },
        leadingIcon = { Icon(Icons.Outlined.WorkspacePremium, contentDescription = null) },
        onClick = {
            onDismiss()
            openPro()
        },
    )
}

/**
 * "n of m clusters used · Add more" over a cluster list, for a free user at or near the
 * allowance ([allowanceHintShown]); Add more runs [beforeOpen] (closing a sheet), then opens the
 * Pro screen at the cluster pack. Nothing without the paywall.
 */
@Composable
fun ClusterAllowanceHint(modifier: Modifier = Modifier, beforeOpen: () -> Unit = {}) {
    if (!BuildConfig.PAYWALL) return
    val app = LocalContext.current.applicationContext as TalosApp
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val access = rememberAccess()
    val contexts = config?.summary?.contexts.orEmpty()
    val slots = allowanceSlots(contexts, access)
    if (!allowanceHintShown(slots, access, lockedContexts(contexts, access).size)) return
    val openAt = LocalOpenProAt.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.pro_status_clusters, slots.used.toString(), slots.allowed.toString()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        IchorTextButton(onClick = {
            beforeOpen()
            openAt(ProAnchor.PACKS)
        }) { Text(stringResource(R.string.pro_add_more)) }
    }
}

/**
 * The first rows of Settings in the Play build behind the paywall: Ichor Pro with what the user
 * has ([proStanding]: free with their clusters, Pro, early buyer), and the tips. Nothing elsewhere.
 */
@Composable
fun ProSettingsRows(onPro: () -> Unit, onFunding: () -> Unit) {
    if (!BuildConfig.PAYWALL) return
    val app = LocalContext.current.applicationContext as TalosApp
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val access = rememberAccess()
    val status = when (proStanding(access, rememberEarlyBuyerShown())) {
        ProStanding.EARLY_BUYER -> stringResource(R.string.pro_settings_early_buyer)
        ProStanding.PRO -> stringResource(R.string.pro_status_on)
        ProStanding.TRIAL -> trialDaysLeft(access).let { pluralStringResource(R.plurals.pro_trial_days_left, it, it) }
        ProStanding.FREE -> allowanceSlots(config?.summary?.contexts.orEmpty(), access).let {
            stringResource(R.string.pro_settings_free, it.used.toString(), it.allowed.toString())
        }
    }
    Column {
        LinkRow(Icons.Outlined.WorkspacePremium, stringResource(R.string.pro_title), status, onPro)
        if (BuildConfig.FEATURE_FUNDING) {
            LinkRow(Icons.Outlined.FavoriteBorder, stringResource(R.string.funding_title), stringResource(R.string.pro_settings_funding_summary), onFunding)
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
    }
}

@Composable
private fun LinkRow(icon: ImageVector, title: String, summary: String, onClick: () -> Unit) {
    IchorListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(summary) },
        leadingContent = { Icon(icon, contentDescription = null) },
        trailingContent = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null) },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}
