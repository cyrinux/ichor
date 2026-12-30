package name.levis.ichor.ui.talosvms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import name.levis.ichor.R
import name.levis.ichor.model.ContextSummary
import name.levis.ichor.model.Feature
import name.levis.ichor.model.allows
import name.levis.ichor.ui.components.RoleNotice
import name.levis.ichor.ui.design.IchorOutlinedButton
import name.levis.ichor.ui.node.HostnameConfirmDialog

/**
 * Edit and Remove of a Talos VM: both are machine config changes, so they need [cluster]'s role
 * to be os:admin (the role notice says so otherwise).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TalosVmConfigRow(cluster: ContextSummary?, onEdit: () -> Unit, onRemove: () -> Unit) {
    val allowed = cluster?.allows(Feature.MACHINE_CONFIG) == true
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IchorOutlinedButton(onClick = onEdit, enabled = allowed) { Text(stringResource(R.string.machine_config_edit)) }
        IchorOutlinedButton(onClick = onRemove, enabled = allowed) { Text(stringResource(R.string.machine_config_remove)) }
    }
    if (!allowed && cluster != null) RoleNotice(Feature.MACHINE_CONFIG, cluster, Modifier.padding(top = 8.dp))
}

/** "New virtual machine" on one node's list (os:admin), or why the role cannot. */
@Composable
fun TalosVmNewButton(cluster: ContextSummary?, onNew: () -> Unit, modifier: Modifier = Modifier) {
    if (cluster?.allows(Feature.MACHINE_CONFIG) == true) {
        IchorOutlinedButton(onClick = onNew, modifier = modifier) {
            Icon(Icons.Outlined.Add, contentDescription = null)
            Text(stringResource(R.string.talos_vm_new))
        }
    } else if (cluster != null) {
        RoleNotice(Feature.MACHINE_CONFIG, cluster, modifier)
    }
}

/** Removing [vm] asks for its name typed, and says its disk volumes stay on their pool. */
@Composable
fun TalosVmRemoveConfirm(vm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val verb = stringResource(R.string.machine_config_remove)
    HostnameConfirmDialog(
        title = stringResource(R.string.talos_vm_remove_title, vm),
        hostname = vm,
        confirmLabel = verb,
        emphasized = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    ) { Text(stringResource(R.string.talos_vm_remove_text)) }
}
