package name.levis.ichor.ui.pod

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.data.podExplainNote
import name.levis.ichor.data.podExplainSubject
import name.levis.ichor.model.KubePod
import name.levis.ichor.model.LogEntry
import name.levis.ichor.model.POD_LOG_TAIL
import name.levis.ichor.model.PodActionId
import name.levis.ichor.model.PodActionItem
import name.levis.ichor.model.PodActionsClient
import name.levis.ichor.model.ShareTarget
import name.levis.ichor.ui.UiState
import name.levis.ichor.ui.app
import name.levis.ichor.ui.components.EmptyText
import name.levis.ichor.ui.components.ErrorBox
import name.levis.ichor.ui.components.ExplainKind
import name.levis.ichor.ui.components.ExplainSheet
import name.levis.ichor.ui.components.InfoNotice
import name.levis.ichor.ui.components.LiveIndicator
import name.levis.ichor.ui.components.LoadingBox
import name.levis.ichor.ui.components.PodUsage
import name.levis.ichor.ui.components.SkeletonStyle
import name.levis.ichor.ui.components.TooltipIconButton
import name.levis.ichor.ui.components.copyToClipboard
import name.levis.ichor.ui.components.rememberKubeTopPod
import name.levis.ichor.ui.components.upwardScrollStaysInSheet
import name.levis.ichor.ui.factory
import name.levis.ichor.ui.logs.AnsiLine
import name.levis.ichor.ui.share.rememberClusterPins
import name.levis.ichor.ui.theme.LocalStatusColors
import name.levis.ichor.ui.workloads.FollowedLog
import name.levis.ichor.ui.workloads.KubeEventsList
import name.levis.ichor.ui.workloads.LogFilterBar
import name.levis.ichor.ui.workloads.LogTemplatesSheet
import name.levis.ichor.ui.workloads.PodLogFollowViewModel
import name.levis.ichor.ui.workloads.deleteSharedLogs
import name.levis.ichor.ui.workloads.podLogTextStyle
import name.levis.ichor.ui.workloads.shareLog

/** The actions the sheet's header shows as buttons rather than chips. */
private val HEADER_ACTIONS = setOf(PodActionId.PIN, PodActionId.SHARE, PodActionId.ADD_TO_HOME)

/**
 * The pod sheet: the pod's log like `kubectl logs` (the last lines, followed live on demand,
 * filtered, copied, shared), and every action of the core's catalogue for it: the chips in the
 * catalogue's order, Pin, Share and Add to home in the header. Its restarts and health come
 * from the catalogue's pod, so a pod opened by name still offers its previous run. Opened on
 * [open]'s mode (its log, the previous run, its events, Explain with AI); a pod that no longer
 * exists says so and shows its events.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PodSheet(
    open: PodSheetOpen,
    client: PodActionsClient,
    runner: PodActionRunner,
    onDismiss: () -> Unit,
    vm: PodLogViewModel = viewModel(key = "pod-log", factory = factory { PodLogViewModel(app.kubeRepository) }),
    followVm: PodLogFollowViewModel = viewModel(key = "pod-log-follow", factory = factory { PodLogFollowViewModel(app.kubeBrowser) }),
) {
    val context = LocalContext.current
    val appContext = context.applicationContext as TalosApp
    val ref = open.ref
    var attempt by remember(ref.key) { mutableIntStateOf(0) }
    val catalogue = rememberPodActionList(ref, client, attempt)
    val list = (catalogue as? UiState.Loaded)?.data
    val state by vm.state.collectAsStateWithLifecycle()
    val followState by followVm.state.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val containers by vm.containers.collectAsStateWithLifecycle()
    val detail by vm.detail.collectAsStateWithLifecycle()
    // The catalogue's pod knows its restarts and health even when opened by name.
    val pod = list?.pod ?: detail ?: ref.known
    val lastTermination = detail?.lastTermination.orEmpty()
    // The pod's events in place of its log: why it does not start, when there is no log yet.
    var events by rememberSaveable(open) { mutableStateOf(open.mode == PodSheetMode.EVENTS) }
    // A pod that no longer exists (a link to it outlived it): its events, which say why.
    val gone = list?.found == false
    LaunchedEffect(gone) { if (gone) events = true }
    // Explain with AI, for a pod in trouble, when the optional AI diagnosis is on.
    var explain by rememberSaveable(open) { mutableStateOf(open.mode == PodSheetMode.EXPLAIN) }
    if (explain) {
        ExplainSheet(
            ExplainKind.POD,
            podExplainSubject(pod),
            podExplainNote(pod),
            onDismiss = { explain = false },
            onLeave = {
                explain = false
                onDismiss()
            },
        )
    }
    // New lines as they are written (`kubectl logs -f`), in place of the last ones read once.
    var follow by rememberSaveable(ref.key) { mutableStateOf(false) }
    val snapshot = (state as? UiState.Loaded)?.data
    val hasText = if (follow) followState.buffer.lines.isNotEmpty() else !snapshot?.text.isNullOrEmpty()
    // The followed lines joined only when asked: up to MAX_FOLLOW_LINES of them.
    val text = { if (follow) followState.buffer.text else snapshot?.text.orEmpty() }
    // Copied and shared without the ANSI escapes the container wrote.
    val scope = rememberCoroutineScope()
    val withPlainText = { use: (String) -> Unit -> scope.launch { use(vm.plainText(text())) } }
    LaunchedEffect(open) { vm.open(ref.known, previous = open.mode == PodSheetMode.PREVIOUS_LOGS) }
    DisposableEffect(vm) {
        onDispose {
            vm.close()
            followVm.clear()
            deleteSharedLogs(context)
        }
    }
    // Stream only while following and visible: toggling off, closing or backgrounding cancels it.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(follow, query.container, lifecycle) {
        if (follow) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { followVm.follow(ref.namespace, ref.name, query.container) }
    }
    // The log read once grouped into its repeated messages; a tap filters the log on one.
    var topMessages by rememberSaveable(ref.key) { mutableStateOf(false) }
    if (topMessages) {
        val lines = remember(snapshot) { snapshot?.text.orEmpty().lines().filter { it.isNotBlank() } }
        LogTemplatesSheet(
            lineCount = lines.size,
            load = { appContext.kubeRepository.logTemplates(lines) },
            onPick = { vm.load(query.copy(filter = query.filter.copy(text = it, regex = false))) },
            onDismiss = { topMessages = false },
        )
    }
    // An observe action of the catalogue switches what the sheet shows.
    val onSheet: (PodSheetMode) -> Unit = { mode ->
        when (mode) {
            PodSheetMode.LOGS -> {
                events = false
                if (query.previous) vm.load(query.copy(previous = false))
            }
            PodSheetMode.PREVIOUS_LOGS -> {
                events = false
                follow = false
                vm.load(query.copy(previous = !query.previous))
            }
            PodSheetMode.EVENTS -> events = !events
            PodSheetMode.EXPLAIN -> explain = true
        }
    }
    val run: (PodActionItem) -> Unit = { item -> runner.run(item, pod, onSheet, container = query.container) }
    val modes = PodSheetModes(events = events, previous = query.previous, follow = follow)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxHeight(0.92f).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(ref.name, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(ref.namespace, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HeaderActions(list?.actions.orEmpty(), ref, run)
                TooltipIconButton(
                    Icons.Outlined.FormatListNumbered,
                    stringResource(R.string.log_templates_title),
                    enabled = !follow && !events && !snapshot?.text.isNullOrEmpty(),
                    onClick = { topMessages = true },
                )
                TooltipIconButton(Icons.Outlined.ContentCopy, stringResource(R.string.pod_logs_copy), enabled = hasText, onClick = {
                    withPlainText {
                        copyLog(context, pod, it)
                        Toast.makeText(context, R.string.pod_logs_copied, Toast.LENGTH_SHORT).show()
                    }
                })
                TooltipIconButton(Icons.Outlined.Share, stringResource(R.string.pod_logs_share), enabled = hasText, onClick = {
                    withPlainText { shareLog(context, ref.name, it) }
                })
            }
            // CPU and memory now, against its limit or request (metrics-server, when there is one).
            rememberKubeTopPod(ref.namespace, ref.name)?.let { PodUsage(it, Modifier.padding(horizontal = 16.dp)) }
            PodSheetChips(
                catalogue = catalogue,
                containers = containers,
                query = query,
                modes = modes,
                followReady = follow || state is UiState.Loaded,
                onContainer = { vm.load(query.copy(container = it)) },
                onFollow = {
                    follow = !follow
                    if (!follow) vm.load()
                },
                onRun = run,
                onRetry = { attempt++ },
                hidden = HEADER_ACTIONS,
            )
            if (gone) {
                Text(
                    stringResource(R.string.pod_gone),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalStatusColors.current.warn,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            PodActionNotes(list?.actions.orEmpty(), Modifier.padding(horizontal = 16.dp))
            if (lastTermination.isNotEmpty()) {
                Text(
                    stringResource(R.string.pod_logs_last_termination, lastTermination),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalStatusColors.current.warn,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            if (follow && !events) {
                LiveIndicator(followState.streaming, followState.error, Modifier.padding(horizontal = 16.dp))
            } else {
                InfoNotice(stringResource(R.string.pod_logs_tail, POD_LOG_TAIL), Modifier.padding(horizontal = 16.dp))
            }
            // A followed log streams as it is written, and events are not lines: nothing to filter.
            if (!follow && !events) LogFilterBar(query.filter, { vm.load(query.copy(filter = it)) })
            Box(Modifier.weight(1f).upwardScrollStaysInSheet()) {
                if (events) {
                    KubeEventsList(ref.namespace, "Pod", ref.name, Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp))
                } else if (follow) {
                    FollowedLog(followState.buffer)
                } else {
                    when (val s = state) {
                        UiState.Loading -> LoadingBox(style = SkeletonStyle.TEXT)
                        is UiState.Failed -> ErrorBox(s.message, { vm.load() })
                        is UiState.Loaded -> LogText(s.data.entries)
                    }
                }
            }
        }
    }
}

/** Pin, Share link and Add to home, as the catalogue lists them, as header buttons. */
@Composable
private fun HeaderActions(items: List<PodActionItem>, ref: PodRef, run: (PodActionItem) -> Unit) {
    val pinned = rememberClusterPins()?.isPinned(ShareTarget.pod(ref.namespace, ref.name)) == true
    items.filter { it.action in HEADER_ACTIONS }.forEach { item ->
        val id = item.action ?: return@forEach
        val icon = when (id) {
            PodActionId.PIN -> if (pinned) Icons.Filled.PushPin else podActionLook.icon(id)
            PodActionId.SHARE -> Icons.Outlined.Link
            else -> podActionLook.icon(id)
        }
        TooltipIconButton(icon, podActionText(id, pinned), enabled = item.enabled, onClick = { run(item) })
    }
}

@Composable
private fun LogText(lines: List<LogEntry>) {
    if (lines.isEmpty()) {
        EmptyText(stringResource(R.string.pod_logs_empty))
        return
    }
    val list = rememberLazyListState()
    // The newest lines are at the end, as in a terminal.
    LaunchedEffect(lines) { list.scrollToItem(lines.lastIndex) }
    SelectionContainer {
        LazyColumn(Modifier.fillMaxWidth(), state = list, contentPadding = PaddingValues(horizontal = 16.dp)) {
            // One styled string per line, laid out only when visible.
            items(lines.size) { i -> AnsiLine(lines[i], style = podLogTextStyle()) }
        }
    }
}

// Logs may hold secrets: kept out of the clipboard preview (honoured from Android 13).
private fun copyLog(context: Context, pod: KubePod, text: String) = copyToClipboard(context, pod.name, text, sensitive = true)
