package name.levis.ichor.ui.talosvms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import name.levis.ichor.R
import name.levis.ichor.model.ContextSummary
import name.levis.ichor.model.Feature
import name.levis.ichor.model.TalosVm
import name.levis.ichor.model.allows
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.RoleNotice
import name.levis.ichor.ui.design.IchorOutlinedButton

/**
 * The VM's serial console (`talosctl hypervisor console`, only while it runs) and its serial log
 * kept on the node (`talosctl logs --kind=vm`): both need [cluster]'s role to be os:admin.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TalosVmConsoleRow(vm: TalosVm, cluster: ContextSummary?, onConsole: () -> Unit, onLogs: () -> Unit) {
    val allowed = cluster?.allows(Feature.TALOS_VM_CONSOLE) == true
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IchorOutlinedButton(onClick = onConsole, enabled = allowed && vm.running) { Text(stringResource(R.string.vm_console)) }
        IchorOutlinedButton(onClick = onLogs, enabled = allowed) { Text(stringResource(R.string.row_logs)) }
    }
    if (allowed && !vm.running) MutedText(stringResource(R.string.vm_console_start_first))
    if (!allowed && cluster != null) RoleNotice(Feature.TALOS_VM_CONSOLE, cluster, Modifier.padding(top = 8.dp))
}
