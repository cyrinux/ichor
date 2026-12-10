package name.levis.ichor.ui.backup

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.ui.components.rememberClusterLabels

/** A cluster a backup can hold: its context [name] (what the backup keeps) and how it is shown. */
internal data class BackupClusterChoice(val name: String, val label: String)

/** The stored clusters, in the app's order, under the names the user sees. */
@Composable
internal fun backupClusters(): List<BackupClusterChoice> {
    val app = LocalContext.current.applicationContext as TalosApp
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val labels = rememberClusterLabels()
    return config?.summary?.contexts.orEmpty().map { BackupClusterChoice(it.name, labels.of(it)) }
}

/** What the backup holds: null when every cluster is [selected] (a full backup), else the names. */
internal fun backupSelectionOf(choices: List<BackupClusterChoice>, selected: Set<String>): Set<String>? =
    if (choices.all { it.name in selected }) null else selected

/** A checkbox per cluster, under one that ticks or clears them all. */
@Composable
internal fun BackupClusterPicker(choices: List<BackupClusterChoice>, selected: Set<String>, onSelected: (Set<String>) -> Unit) {
    val all = choices.all { it.name in selected }
    Column {
        Text(stringResource(R.string.backup_clusters), style = MaterialTheme.typography.labelLarge)
        CheckRow(stringResource(R.string.backup_clusters_all), all) {
            onSelected(if (all) emptySet() else choices.map { it.name }.toSet())
        }
        choices.forEach { choice ->
            CheckRow(choice.label, choice.name in selected) {
                onSelected(if (choice.name in selected) selected - choice.name else selected + choice.name)
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onToggle: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() }),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label)
    }
}
