package name.levis.ichor.ui.pro

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import name.levis.ichor.ui.theme.LocalStatusColors
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.model.ContextSummary
import name.levis.ichor.selectCluster
import name.levis.ichor.ui.components.EmptyState
import name.levis.ichor.ui.components.SectionTitle
import name.levis.ichor.ui.components.pageContent
import name.levis.ichor.ui.components.rememberClusterLabels
import name.levis.ichor.ui.design.IchorButton
import name.levis.ichor.ui.design.IchorOutlinedButton
import name.levis.ichor.ui.design.IchorScaffold
import name.levis.ichor.ui.design.IchorTextButton
import name.levis.ichor.ui.design.IchorTopAppBar

/**
 * The overview of the cluster on screen, unless the allowance locks it (Play build, over the
 * free clusters): then what to do instead, unlock ([LocalOpenPro]), switch to a cluster that is
 * not locked, or manage the clusters ([onManage], where removing one is always allowed). The
 * locked cluster stays stored. Without the paywall it is always [content].
 */
@Composable
fun LockedClusterGate(onManage: () -> Unit, content: @Composable () -> Unit) {
    val locked = rememberLockedContexts()
    val app = LocalContext.current.applicationContext as TalosApp
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val active = config?.activeContext
    if (active == null || active !in locked) {
        content()
        return
    }
    val others = config?.summary?.contexts.orEmpty().filter { it.name !in locked }
    LockedClusterScreen(others, onSwitch = { app.selectCluster(it) }, onManage = onManage)
}

/**
 * Under a cluster the allowance does not cover (an import row, "New Talos cluster"): [text]
 * says what happens to it, with an Unlock that opens the Pro screen.
 */
@Composable
fun AllowanceNotice(@StringRes text: Int, modifier: Modifier = Modifier) {
    val openPro = LocalOpenPro.current
    Row(modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        LockIcon()
        Text(
            stringResource(text),
            style = MaterialTheme.typography.bodyMedium,
            color = LocalStatusColors.current.warn,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        IchorTextButton(onClick = openPro) { Text(stringResource(R.string.pro_unlock)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LockedClusterScreen(others: List<ContextSummary>, onSwitch: (String) -> Unit, onManage: () -> Unit) {
    val openPro = LocalOpenPro.current
    val labels = rememberClusterLabels()
    IchorScaffold(topBar = { IchorTopAppBar(title = { Text(stringResource(R.string.pro_cluster_locked_title)) }) }) { padding ->
        Column(
            Modifier.pageContent(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EmptyState(Icons.Outlined.Lock, stringResource(R.string.pro_cluster_locked_body)) {
                IchorButton(onClick = openPro) { Text(stringResource(R.string.pro_unlock)) }
            }
            if (others.isNotEmpty()) SectionTitle(stringResource(R.string.clusters_switch))
            others.forEach { context ->
                IchorOutlinedButton(onClick = { onSwitch(context.name) }, modifier = Modifier.fillMaxWidth()) { Text(labels.of(context)) }
            }
            IchorTextButton(onClick = onManage, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.clusters_manage)) }
        }
    }
}
