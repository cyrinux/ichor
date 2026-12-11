package name.levis.ichor.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import name.levis.ichor.ui.design.IchorOutlinedButton
import androidx.compose.material3.Text
import name.levis.ichor.ui.design.IchorTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import name.levis.ichor.R
import name.levis.ichor.data.ConfigRepository
import name.levis.ichor.data.KeyProtection
import name.levis.ichor.ui.backup.BackupSection
import name.levis.ichor.ui.backup.backupViewModel
import name.levis.ichor.ui.backup.rememberBackupAction
import name.levis.ichor.ui.components.InfoRow
import name.levis.ichor.ui.components.SectionTitle
import name.levis.ichor.ui.node.HostnameConfirmDialog

/**
 * Settings → Clusters & backup: what concerns every cluster, the encryption key, adding a cluster,
 * back up / restore and deleting every cluster. What acts on one cluster is in its menus.
 */
@Composable
fun ClustersSection(configs: ConfigRepository, onReimport: () -> Unit, onCleared: () -> Unit) {
    val config by configs.config.collectAsStateWithLifecycle()
    // Keystore calls: read off the main thread, again only when the stored config changes.
    val keyProtection by produceState<KeyProtection?>(null, config) { value = withContext(Dispatchers.IO) { configs.keyProtection() } }
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    val backupVm = backupViewModel()
    val backup = rememberBackupAction(backupVm)

    SectionTitle(stringResource(R.string.settings_section_config))
    keyProtection?.let {
        InfoRow(stringResource(R.string.settings_encryption_key), stringResource(R.string.settings_encryption_value, stringResource(it.label)))
    }
    IchorOutlinedButton(onClick = onReimport, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.settings_import_new)) }
    BackupSection(hasConfig = config != null, vm = backupVm)
    IchorOutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.settings_delete_config))
    }

    // Every cluster's client keys go, for good without a backup: typed, like a reboot.
    if (confirmDelete) {
        HostnameConfirmDialog(
            title = stringResource(R.string.settings_delete_title),
            hostname = DELETE_ALL_TOKEN,
            confirmLabel = stringResource(R.string.common_delete),
            onConfirm = {
                confirmDelete = false
                scope.launch {
                    configs.clear()
                    onCleared()
                }
            },
            onDismiss = { confirmDelete = false },
        ) {
            Text(stringResource(R.string.settings_delete_body))
            if (config != null) {
                IchorTextButton(onClick = {
                    confirmDelete = false
                    backup()
                }) { Text(stringResource(R.string.settings_delete_backup_first)) }
            }
        }
    }
}

/** What to type to delete every cluster; not translated, like a hostname. */
private const val DELETE_ALL_TOKEN = "DELETE"
