package name.levis.ichor.ui.join

import androidx.compose.runtime.getValue
import name.levis.ichor.ui.components.ClusterScreenTitle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import name.levis.ichor.ui.design.IchorButton
import androidx.compose.material3.ExperimentalMaterial3Api
import name.levis.ichor.ui.design.IchorFilterChip
import androidx.compose.material3.MaterialTheme
import name.levis.ichor.ui.design.IchorScaffold
import androidx.compose.material3.Text
import name.levis.ichor.ui.design.IchorTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import name.levis.ichor.ui.design.IchorTextButton
import name.levis.ichor.ui.design.IchorOutlinedButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import name.levis.ichor.R
import name.levis.ichor.data.NodeLifecycleRepository
import name.levis.ichor.model.BootMedia
import name.levis.ichor.model.bootArchitectures
import name.levis.ichor.ui.UiState
import name.levis.ichor.ui.app
import name.levis.ichor.ui.components.BackButton
import name.levis.ichor.ui.components.ErrorBox
import name.levis.ichor.ui.components.InfoNotice
import name.levis.ichor.ui.components.LoadingBox
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.SectionCard
import name.levis.ichor.ui.components.SectionTitle
import name.levis.ichor.ui.components.ToggleRow
import name.levis.ichor.ui.components.pageContent
import name.levis.ichor.ui.factory
import name.levis.ichor.ui.uiStateOf

/** What the active cluster's new machine boots from, for the architecture and Secure Boot chosen. */
class BootMediaViewModel(private val lifecycle: NodeLifecycleRepository) : ViewModel() {
    /** "" until the first answer: the template member's architecture. */
    private val _arch = MutableStateFlow("")
    val arch: StateFlow<String> = _arch.asStateFlow()
    private val _secureBoot = MutableStateFlow(false)
    val secureBoot: StateFlow<Boolean> = _secureBoot.asStateFlow()
    private val _media = MutableStateFlow<UiState<BootMedia>>(UiState.Loading)
    val media: StateFlow<UiState<BootMedia>> = _media.asStateFlow()
    private var loading: Job? = null

    /** On Omni, the labels to sign into the join token. */
    private var omniLabels: String? = null

    init {
        load()
    }

    fun load() {
        loading?.cancel()
        _media.value = UiState.Loading
        loading = viewModelScope.launch {
            _media.value = uiStateOf {
                val labels = omniLabels
                if (labels == null) {
                    lifecycle.nodeBootMedia("", _arch.value, _secureBoot.value)
                } else {
                    lifecycle.nodeBootMediaOmni("", _arch.value, _secureBoot.value, labels)
                }
            }
            (_media.value as? UiState.Loaded)?.data?.let { _arch.value = it.arch }
        }
    }

    fun setOmniLabels(labelsJson: String) {
        if (labelsJson == omniLabels) return
        omniLabels = labelsJson
        load()
    }

    fun selectArch(arch: String) {
        if (arch == _arch.value) return
        _arch.value = arch
        load()
    }

    fun setSecureBoot(on: Boolean) {
        _secureBoot.value = on
        load()
    }
}

/**
 * "Boot a new machine…": the phone cannot serve a network boot (privileged ports), so it hands
 * over what does: the booter command for a laptop of the machine's network, the ISO, the iPXE
 * URL, on Omni the join arguments, and for a cloud host the user data to paste, or the server
 * Ichor creates where it can: only what the chosen path needs ([initialPath], null asks). [onAddNode]
 * continues with the machine in maintenance mode; null on Omni, which adds the machine itself
 * once it boots. [onAllocate] opens Allocate in Omni, where there is something to show (Omni, the
 * demo's samples). On Omni the role and labels chosen here are signed into the join token.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BootMediaScreen(
    onBack: () -> Unit,
    onAddNode: (() -> Unit)?,
    onAllocate: (() -> Unit)? = null,
    initialPath: AddNodePath? = null,
    vm: BootMediaViewModel = viewModel(key = "boot-media", factory = factory { BootMediaViewModel(app.nodeLifecycleRepository) }),
    labelsVm: OmniLabelsViewModel = viewModel(key = "omni-labels", factory = factory { OmniLabelsViewModel(app.nodeLifecycleRepository) }),
) {
    val media by vm.media.collectAsStateWithLifecycle()
    val arch by vm.arch.collectAsStateWithLifecycle()
    val secureBoot by vm.secureBoot.collectAsStateWithLifecycle()
    val omni = onAddNode == null
    val labelsJson by labelsVm.labelsJson.collectAsStateWithLifecycle()
    var path by rememberSaveable { mutableStateOf(initialPath) }
    var provider by rememberSaveable { mutableStateOf<CloudProvider?>(null) }
    LaunchedEffect(omni, labelsJson) { if (omni) vm.setOmniLabels(labelsJson) }
    IchorScaffold(
        topBar = {
            IchorTopAppBar(
                title = { ClusterScreenTitle(stringResource(if (path == AddNodePath.MACHINE) R.string.boot_media_title else R.string.join_node_title)) },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        Column(
            Modifier.pageContent(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (path) {
                null -> AddNodeChooser { path = it }
                AddNodePath.CLOUD -> {
                    SectionTitle(stringResource(R.string.add_node_provider))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CloudProvider.entries.forEach { p ->
                            IchorFilterChip(
                                selected = p == provider,
                                onClick = { provider = p },
                                label = { Text(p.label ?: stringResource(R.string.add_node_provider_other)) },
                            )
                        }
                    }
                    when (val chosen = provider) {
                        null -> Unit
                        // Ichor can call these providers' APIs: it creates the machine itself.
                        CloudProvider.HETZNER -> {
                            Text(stringResource(if (omni) R.string.add_node_howto_hetzner_omni else R.string.add_node_howto_hetzner), style = MaterialTheme.typography.bodyMedium)
                            if (omni) OmniLabelsCard(labelsVm)
                            CloudUserDataCard(omni = omni, omniLabelsJson = labelsJson, create = chosen, onAllocate = onAllocate)
                        }
                        CloudProvider.AWS -> {
                            Text(stringResource(if (omni) R.string.aws_howto_omni else R.string.aws_howto), style = MaterialTheme.typography.bodyMedium)
                            if (omni) OmniLabelsCard(labelsVm)
                            CloudUserDataCard(omni = omni, omniLabelsJson = labelsJson, create = chosen, onAllocate = onAllocate)
                        }
                        CloudProvider.AZURE -> {
                            Text(stringResource(if (omni) R.string.azure_howto_omni else R.string.azure_howto), style = MaterialTheme.typography.bodyMedium)
                            if (omni) OmniLabelsCard(labelsVm)
                            CloudUserDataCard(omni = omni, omniLabelsJson = labelsJson, create = chosen, onAllocate = onAllocate)
                        }
                        CloudProvider.GCP -> {
                            Text(stringResource(if (omni) R.string.gcp_howto_omni else R.string.gcp_howto), style = MaterialTheme.typography.bodyMedium)
                            if (omni) OmniLabelsCard(labelsVm)
                            CloudUserDataCard(omni = omni, omniLabelsJson = labelsJson, create = chosen, onAllocate = onAllocate)
                        }
                        CloudProvider.OVHCLOUD -> {
                            Text(stringResource(if (omni) R.string.ovh_howto_omni else R.string.ovh_howto), style = MaterialTheme.typography.bodyMedium)
                            if (omni) OmniLabelsCard(labelsVm)
                            CloudUserDataCard(omni = omni, omniLabelsJson = labelsJson, create = chosen, onAllocate = onAllocate)
                        }
                        CloudProvider.SCALEWAY -> {
                            Text(stringResource(if (omni) R.string.scaleway_howto_omni else R.string.scaleway_howto), style = MaterialTheme.typography.bodyMedium)
                            if (omni) OmniLabelsCard(labelsVm)
                            CloudUserDataCard(omni = omni, omniLabelsJson = labelsJson, create = chosen, onAllocate = onAllocate)
                        }
                        // A server at a cloud provider boots its own image and reads the config as user data.
                        else -> {
                            if (omni) OmniLabelsCard(labelsVm)
                            CloudUserDataCard(omni = omni, omniLabelsJson = labelsJson, imagePlatform = chosen.platform, onAllocate = onAllocate)
                        }
                    }
                }
                AddNodePath.MACHINE -> {
                    MutedText(stringResource(R.string.boot_media_intro))
                    if (omni) OmniLabelsCard(labelsVm)
                    when (val state = media) {
                        UiState.Loading -> LoadingBox()
                        is UiState.Failed -> {
                            // Keep the choices: an architecture or Secure Boot the OS has no media for can be undone here.
                            TargetChoices(arch, secureBoot, vm::selectArch, vm::setSecureBoot)
                            ErrorBox(state.message, vm::load)
                        }
                        is UiState.Loaded -> {
                            TargetCard(state.data, arch, secureBoot, vm::selectArch, vm::setSecureBoot)
                            MediaCards(state.data)
                        }
                    }
                    if (onAddNode != null) {
                        IchorButton(onClick = onAddNode, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.boot_media_machine_up)) }
                    } else {
                        InfoNotice(stringResource(R.string.boot_media_omni_next))
                    }
                }
            }
            onAllocate?.let {
                IchorOutlinedButton(onClick = it, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.omni_allocate_title)) }
            }
            if (path != null) IchorTextButton(onClick = { path = null }) { Text(stringResource(R.string.add_node_other_way)) }
        }
    }
}

/** The version and schematic the media boot, and the choices that change them. */
@Composable
private fun TargetCard(media: BootMedia, arch: String, secureBoot: Boolean, onArch: (String) -> Unit, onSecureBoot: (Boolean) -> Unit) {
    val source = when {
        media.fromHeimdallRelease -> stringResource(R.string.boot_media_release_files)
        media.fromMember -> stringResource(R.string.boot_media_schematic_member, media.templateNode)
        else -> stringResource(R.string.boot_media_schematic_default)
    }
    val title = if (media.fromHeimdallRelease) "HeimdallOS ${media.talosVersion}" else stringResource(R.string.boot_media_target, media.talosVersion)
    SectionCard(title, subtitle = source) {
        if (media.schematic.isNotBlank()) Text(media.schematic, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        TargetChoices(arch, secureBoot, onArch, onSecureBoot)
        media.warnings.forEach { InfoNotice(it) }
    }
}

@Composable
private fun TargetChoices(arch: String, secureBoot: Boolean, onArch: (String) -> Unit, onSecureBoot: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        bootArchitectures.forEach { a ->
            IchorFilterChip(selected = a == arch, onClick = { onArch(a) }, label = { Text(a) })
        }
    }
    ToggleRow(stringResource(R.string.boot_media_secure_boot), secureBoot, onSecureBoot)
}

/** One card per medium the media hold: a blank value (HeimdallOS has no iPXE script or booter) is not drawn. */
@Composable
private fun MediaCards(media: BootMedia) {
    BootMediaCardOf(
        stringResource(R.string.boot_media_booter),
        listOf(BootValue("docker", media.booterDocker), BootValue("podman", media.booterPodman)),
        hint = stringResource(R.string.boot_media_booter_hint),
    )
    BootMediaCardOf(stringResource(R.string.boot_media_iso), listOf(BootValue("", media.iso)))
    BootMediaCardOf(stringResource(R.string.boot_media_ipxe), listOf(BootValue("", media.ipxe)))
    BootMediaCardOf(
        stringResource(R.string.boot_media_pxe_files),
        listOf(BootValue("kernel", media.kernel), BootValue("initramfs", media.initramfs), BootValue("cmdline", media.cmdline)),
    )
    media.omni?.let { omni ->
        BootMediaCardOf(
            stringResource(R.string.boot_media_omni),
            listOf(BootValue("docker", omni.booterDocker), BootValue("podman", omni.booterPodman), BootValue("kernel args", omni.kernelArgs)),
            hint = stringResource(R.string.boot_media_omni_hint),
            sensitive = true,
        )
    }
}

/** [BootMediaCard] with the blank values left out, and nothing at all when every value is blank. */
@Composable
private fun BootMediaCardOf(title: String, values: List<BootValue>, hint: String? = null, sensitive: Boolean = false) {
    val shown = values.filter { it.text.isNotBlank() }
    if (shown.isNotEmpty()) BootMediaCard(title, shown, hint = hint, sensitive = sensitive)
}
