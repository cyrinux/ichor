package name.levis.ichor.ui.join

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import name.levis.ichor.R
import name.levis.ichor.model.OVHImageCost
import name.levis.ichor.model.OVHImageSpec
import name.levis.ichor.model.hourlyPrice
import name.levis.ichor.ui.UiState
import name.levis.ichor.ui.components.ErrorBox
import name.levis.ichor.ui.components.InfoNotice
import name.levis.ichor.ui.components.LoadingBox
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.copyToClipboard
import name.levis.ichor.ui.design.IchorAlertDialog
import name.levis.ichor.ui.design.IchorButton
import name.levis.ichor.ui.design.IchorOutlinedButton
import name.levis.ichor.ui.design.IchorTextButton
import name.levis.ichor.ui.theme.LocalStatusColors
import name.levis.ichor.ui.uiStateOf

/**
 * "Make a Talos image" at OVHcloud: what is created, kept and deleted, the region the snapshot goes
 * to, the IAM policy the run needs, and the cost line, then a plain confirmation: nothing of the
 * cluster is touched and the helper is deleted afterwards. The demo shows the core's sample cost;
 * its run is refused by the core.
 */
@Composable
internal fun OVHImageSheet(
    region: String,
    template: String,
    demo: Boolean,
    estimate: suspend (region: String) -> OVHImageCost,
    policy: suspend () -> String,
    onStart: (OVHImageSpec) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalStatusColors.current
    var cost by remember { mutableStateOf<UiState<OVHImageCost>>(UiState.Loading) }
    var retry by remember { mutableIntStateOf(0) }

    LaunchedEffect(region, retry) {
        cost = UiState.Loading
        cost = uiStateOf { estimate(region) }
    }

    IchorAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gcp_make_image)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MutedText(stringResource(R.string.ovh_image_intro))
                MutedText(stringResource(R.string.ovh_image_place, region))
                OVHPolicyRow(policy)
                if (demo) InfoNotice(stringResource(R.string.hetzner_demo))
                when (val state = cost) {
                    UiState.Loading -> LoadingBox()
                    is UiState.Failed -> ErrorBox(state.message, { retry++ })
                    is UiState.Loaded -> Text(ovhImageCostLine(state.data), color = colors.warn, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            IchorButton(
                onClick = { onStart(OVHImageSpec(templateNode = template, region = region)) },
                enabled = cost is UiState.Loaded,
            ) { Text(stringResource(R.string.azure_image_confirm)) }
        },
        dismissButton = { IchorTextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/**
 * The image run's actions came after the first service accounts: the hint and the card's "Copy the
 * IAM policy". Shown in the sheet and under a failed run, whose own message is shown as it is.
 */
@Composable
internal fun OVHPolicyRow(policy: suspend () -> String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.ovh_copy_policy)
    MutedText(stringResource(R.string.ovh_image_policy_hint))
    IchorOutlinedButton(onClick = { scope.launch { copyToClipboard(context, title, policy()) } }) { Text(title) }
}

/** "A few minutes of d2-2 (0.0099 EUR/h), then the snapshot…", or the same without the price. */
@Composable
private fun ovhImageCostLine(cost: OVHImageCost): String =
    cost.hourlyPrice?.let { stringResource(R.string.ovh_image_cost, cost.flavor, it) }
        ?: stringResource(R.string.ovh_image_cost_unknown, cost.flavor)
