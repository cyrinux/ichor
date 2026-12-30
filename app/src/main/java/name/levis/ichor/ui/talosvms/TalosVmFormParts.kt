package name.levis.ichor.ui.talosvms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import name.levis.ichor.R
import name.levis.ichor.model.TalosVmForm
import name.levis.ichor.model.TalosVmFormDisk
import name.levis.ichor.model.TalosVmFormInterface
import name.levis.ichor.model.TalosVmOptions
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.SectionTitle
import name.levis.ichor.ui.components.TooltipIconButton
import name.levis.ichor.ui.design.IchorTextButton
import name.levis.ichor.ui.join.GCPDropdown

/** The form's disks: each with its pool, a blank disk or a content library's file, and its size; add and remove. */
@Composable
internal fun TalosVmDisksSection(
    options: TalosVmOptions,
    form: TalosVmForm,
    problems: List<String>,
    onChange: ((TalosVmForm) -> TalosVmForm) -> Unit,
) {
    SectionTitle(stringResource(R.string.vm_disks), Modifier.padding(top = 8.dp))
    form.disks.forEachIndexed { index, disk ->
        DiskFields(options, disk, onRemove = { onChange { f -> f.copy(disks = f.disks.filterIndexed { i, _ -> i != index }) } }) { change ->
            onChange { f -> f.copy(disks = f.disks.mapIndexed { i, d -> if (i == index) change(d) else d }) }
        }
    }
    Problems(problems)
    IchorTextButton(onClick = { onChange { it.withNewDisk(options.pools.firstOrNull()?.name.orEmpty()) } }) {
        Icon(Icons.Outlined.Add, contentDescription = null)
        Text(stringResource(R.string.talos_vm_form_add_disk))
    }
}

@Composable
private fun DiskFields(options: TalosVmOptions, disk: TalosVmFormDisk, onRemove: () -> Unit, onChange: ((TalosVmFormDisk) -> TalosVmFormDisk) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        NameRow(disk.name, stringResource(R.string.machine_config_remove), onRemove)
        GCPDropdown(
            label = stringResource(R.string.talos_vm_form_pool),
            choices = options.pools.map { it.name to it.name },
            selected = disk.pool,
        ) { v -> onChange { it.copy(pool = v) } }
        GCPDropdown(
            label = stringResource(R.string.talos_vm_form_source),
            choices = listOf("" to stringResource(R.string.talos_vm_form_blank)) + (options.images + listOfNotNull(disk.image.ifEmpty { null })).distinct().map { it to it },
            selected = disk.image,
        ) { v -> onChange { it.copy(image = v, blank = v.isEmpty()) } }
        if (disk.isCdrom) {
            MutedText(stringResource(R.string.talos_vm_form_cdrom))
        } else {
            NumberField(disk.sizeGiB, stringResource(R.string.talos_vm_form_size), total = null, over = false, modifier = Modifier.fillMaxWidth()) { v ->
                onChange { it.copy(sizeGiB = v) }
            }
        }
    }
}

/** The form's network interfaces: each on a link, joined to a bridge or through a macvtap; add and remove. */
@Composable
internal fun TalosVmInterfacesSection(
    options: TalosVmOptions,
    form: TalosVmForm,
    problems: List<String>,
    onChange: ((TalosVmForm) -> TalosVmForm) -> Unit,
) {
    SectionTitle(stringResource(R.string.talos_vms_interfaces), Modifier.padding(top = 8.dp))
    form.interfaces.forEachIndexed { index, nic ->
        InterfaceFields(options, nic, onRemove = { onChange { f -> f.copy(interfaces = f.interfaces.filterIndexed { i, _ -> i != index }) } }) { change ->
            onChange { f -> f.copy(interfaces = f.interfaces.mapIndexed { i, n -> if (i == index) change(n) else n }) }
        }
    }
    Problems(problems)
    IchorTextButton(onClick = { onChange { it.withNewInterface(options.links.firstOrNull { l -> l.isBridge } ?: options.links.firstOrNull()) } }) {
        Icon(Icons.Outlined.Add, contentDescription = null)
        Text(stringResource(R.string.talos_vm_form_add_interface))
    }
}

@Composable
private fun InterfaceFields(
    options: TalosVmOptions,
    nic: TalosVmFormInterface,
    onRemove: () -> Unit,
    onChange: ((TalosVmFormInterface) -> TalosVmFormInterface) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        NameRow(nic.name, stringResource(R.string.machine_config_remove), onRemove)
        val links = options.links.map { it.name to "${it.name} (${it.kind})" } +
            listOfNotNull(nic.link.takeIf { l -> l.isNotEmpty() && options.links.none { it.name == l } }?.let { it to it })
        GCPDropdown(label = stringResource(R.string.talos_vm_form_link), choices = links, selected = nic.link) { v ->
            onChange { it.copy(link = v, attachment = TalosVmForm.attachmentFor(options.links.firstOrNull { l -> l.name == v })) }
        }
        GCPDropdown(
            label = stringResource(R.string.talos_vm_form_attachment),
            choices = listOf(TalosVmForm.ATTACH_BRIDGE, TalosVmForm.ATTACH_MACVTAP).map { it to it },
            selected = nic.attachment.ifEmpty { TalosVmForm.ATTACH_MACVTAP },
        ) { v -> onChange { it.copy(attachment = v) } }
    }
}

/** A disk's or an interface's name, with its remove button. */
@Composable
private fun NameRow(name: String, removeLabel: String, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TooltipIconButton(Icons.Outlined.Delete, "$removeLabel $name", onClick = onRemove)
    }
}
