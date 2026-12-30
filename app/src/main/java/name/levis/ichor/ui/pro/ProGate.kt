package name.levis.ichor.ui.pro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import name.levis.ichor.R
import name.levis.ichor.data.ProFeature
import name.levis.ichor.ui.components.BackButton
import name.levis.ichor.ui.components.EmptyState
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.pageContent
import name.levis.ichor.ui.design.IchorButton
import name.levis.ichor.ui.design.IchorCard
import name.levis.ichor.ui.design.IchorScaffold
import name.levis.ichor.ui.design.IchorTopAppBar

/**
 * A screen of a Pro [feature]: its [content] while the user may use it, else what it is and a
 * way to unlock it ([onUnlock]: the Pro screen). Without the paywall it is always [content].
 * [context] is the cluster the screen belongs to when its route names one (else the active one).
 */
@Composable
fun ProGate(
    feature: ProFeature,
    onBack: () -> Unit,
    onUnlock: () -> Unit,
    context: String? = null,
    content: @Composable () -> Unit,
) {
    if (rememberLocked(feature, context)) LockedFeatureScreen(feature, onBack, onUnlock) else content()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LockedFeatureScreen(feature: ProFeature, onBack: () -> Unit, onUnlock: () -> Unit) {
    IchorScaffold(
        topBar = { IchorTopAppBar(title = { Text(stringResource(R.string.pro_title)) }, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        Column(Modifier.pageContent(padding).fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
            EmptyState(Icons.Outlined.Lock, stringResource(R.string.pro_locked_feature, stringResource(feature.title))) {
                IchorButton(onClick = onUnlock) { Text(stringResource(R.string.pro_unlock)) }
            }
        }
    }
}

/**
 * A part of a screen that belongs to a Pro [feature] (Settings → AI's on-device model): its
 * [content] while the user may use it, else a card saying it is part of Pro.
 */
@Composable
fun ProSection(feature: ProFeature, content: @Composable () -> Unit) {
    if (!rememberLocked(feature)) {
        content()
        return
    }
    val openPro = LocalOpenPro.current
    IchorCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            LockIcon()
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(stringResource(feature.title), style = MaterialTheme.typography.titleSmall)
                MutedText(stringResource(R.string.pro_locked_feature, stringResource(feature.title)))
            }
            IchorButton(onClick = openPro) { Text(stringResource(R.string.pro_unlock)) }
        }
    }
}
