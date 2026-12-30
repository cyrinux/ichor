package name.levis.ichor.ui.pro

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.VolunteerActivism
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import name.levis.ichor.R
import name.levis.ichor.data.ProFeature
import name.levis.ichor.data.ProOnboardingVariant
import name.levis.ichor.data.listedFeatures
import name.levis.ichor.ui.components.SectionTitle
import name.levis.ichor.ui.design.IchorButton
import name.levis.ichor.ui.design.IchorOutlinedCard
import name.levis.ichor.ui.design.IchorTextButton

/**
 * The "Free vs Pro" page, full screen: what stays free, what Pro adds and Play's prices, with
 * "Continue free" first; for an early buyer, the thanks and the same list as unlocked; at the
 * start of the week of Pro, what it unlocks and what stays free after; at its end, the prices
 * first and "Continue free" below. Back, like either button, dismisses it for good.
 */
@Composable
internal fun ProOnboardingPage(variant: ProOnboardingVariant, onContinue: () -> Unit, onSeePro: () -> Unit) {
    Dialog(
        onDismissRequest = onContinue,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when (variant) {
                        ProOnboardingVariant.FREE -> FreeContent(onContinue, onSeePro)
                        ProOnboardingVariant.THANKS -> ThanksContent(onContinue)
                        ProOnboardingVariant.TRIAL -> TrialContent(onContinue, onSeePro)
                        ProOnboardingVariant.TRIAL_ENDED -> TrialEndedContent(onContinue, onSeePro)
                    }
                }
            }
        }
    }
}

@Composable
private fun FreeContent(onContinue: () -> Unit, onSeePro: () -> Unit) {
    Header(Icons.Outlined.WorkspacePremium, stringResource(R.string.pro_onboarding_title), stringResource(R.string.pro_onboarding_intro))
    FreeTierCard(stringResource(R.string.pro_onboarding_free_title), stringResource(R.string.pro_onboarding_free_body))
    FeatureList(stringResource(R.string.pro_onboarding_pro_title))
    ProOnboardingOffers()
    Spacer(Modifier.height(4.dp))
    IchorButton(onClick = onContinue, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pro_onboarding_continue_free)) }
    IchorTextButton(onClick = onSeePro, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pro_offer_see)) }
}

@Composable
private fun ThanksContent(onContinue: () -> Unit) {
    Header(Icons.Outlined.VolunteerActivism, stringResource(R.string.pro_onboarding_thanks_title), stringResource(R.string.pro_onboarding_thanks_body))
    FeatureList(stringResource(R.string.pro_onboarding_unlocked_title))
    Spacer(Modifier.height(4.dp))
    IchorButton(onClick = onContinue, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pro_onboarding_continue)) }
}

/** The week of Pro has just started: everything it unlocks, then what stays free after it. */
@Composable
private fun TrialContent(onContinue: () -> Unit, onSeePro: () -> Unit) {
    Header(Icons.Outlined.AutoAwesome, stringResource(R.string.pro_trial_title), stringResource(R.string.pro_trial_intro))
    FeatureList(stringResource(R.string.pro_trial_unlocked_title), perks = false)
    FreeTierCard(stringResource(R.string.pro_trial_after_title), stringResource(R.string.pro_trial_free_body))
    Spacer(Modifier.height(4.dp))
    IchorButton(onClick = onContinue, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pro_trial_start)) }
    IchorTextButton(onClick = onSeePro, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pro_offer_see)) }
}

/** The week of Pro is over: keeping it (the prices) first, then what stays free. */
@Composable
private fun TrialEndedContent(onContinue: () -> Unit, onSeePro: () -> Unit) {
    Header(Icons.Outlined.WorkspacePremium, stringResource(R.string.pro_trial_ended_title), stringResource(R.string.pro_trial_ended_intro))
    FeatureList(stringResource(R.string.pro_trial_keep_title))
    ProOnboardingOffers()
    FreeTierCard(stringResource(R.string.pro_onboarding_free_title), stringResource(R.string.pro_trial_free_body))
    Spacer(Modifier.height(4.dp))
    IchorButton(onClick = onSeePro, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pro_trial_keep)) }
    IchorTextButton(onClick = onContinue, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pro_onboarding_continue_free)) }
}

/** What stays free ([body]), under [title]. */
@Composable
private fun FreeTierCard(title: String, body: String) {
    IchorOutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 12.dp).semantics { heading() },
                )
            }
            Text(body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** A calm round icon, the headline and one line under it. */
@Composable
private fun Header(icon: ImageVector, title: String, intro: String) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(80.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(40.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            intro,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Every cluster, then what Pro unlocks ([listedFeatures]), the Plus perks last unless not
 * [perks] (the trial does not give them); each with its icon.
 */
@Composable
private fun FeatureList(title: String, perks: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(title)
        FeatureRow(Icons.Outlined.AllInclusive, stringResource(R.string.pro_onboarding_clusters))
        listedFeatures(paywall = true, rememberAccess().trialTier).filter { perks || !it.perk }.sortedBy { it.perk }.forEach { FeatureRow(it.icon(), stringResource(it.title)) }
    }
}

@Composable
private fun FeatureRow(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(36.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(20.dp))
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 14.dp))
    }
}

private fun ProFeature.icon(): ImageVector = when (this) {
    ProFeature.ALTERNATE_ICONS -> Icons.Outlined.Palette
    ProFeature.WATCH_ACKNOWLEDGE -> Icons.Outlined.Watch
    ProFeature.FLEET -> Icons.Outlined.Hub
    ProFeature.AI -> Icons.Outlined.AutoAwesome
    ProFeature.RUNBOOKS -> Icons.Outlined.Checklist
    ProFeature.REPO_EDIT -> Icons.Outlined.AccountTree
    ProFeature.CAPTURE -> Icons.Outlined.NetworkCheck
    ProFeature.TALOS_VMS -> Icons.Outlined.Computer
    ProFeature.ACTIONS -> Icons.Outlined.Terminal
}
