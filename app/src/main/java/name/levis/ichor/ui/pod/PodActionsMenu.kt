package name.levis.ichor.ui.pod

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.model.PodActionId
import name.levis.ichor.model.PodActionItem
import name.levis.ichor.model.PodActionList
import name.levis.ichor.model.PodActionsClient
import name.levis.ichor.model.ShareTarget
import name.levis.ichor.ui.UiState
import name.levis.ichor.ui.asString
import name.levis.ichor.ui.cancellableCatching
import name.levis.ichor.ui.components.ErrorBox
import name.levis.ichor.ui.components.LoadingBox
import name.levis.ichor.ui.components.SkeletonStyle
import name.levis.ichor.ui.components.denialText
import name.levis.ichor.ui.logsearch.openInLogsBackendLabel
import name.levis.ichor.ui.logsearch.rememberLogsBackend
import name.levis.ichor.ui.share.rememberClusterPins
import name.levis.ichor.ui.uiText

/** What the core is told about this app: Android, whether AI diagnosis is on and the cluster has a logs backend. */
@Composable
internal fun rememberPodActionsClient(): PodActionsClient {
    val app = LocalContext.current.applicationContext as TalosApp
    val ai by app.aiPreferences.settings.collectAsStateWithLifecycle()
    val backend = rememberLogsBackend() != null
    return remember(ai.enabled, backend) { PodActionsClient.ANDROID.copy(ai = ai.enabled, logsBackend = backend) }
}

/** [ref]'s actions from the core's catalogue, read when shown and again on [attempt] (a retry). */
@Composable
internal fun rememberPodActionList(ref: PodRef, client: PodActionsClient, attempt: Int): UiState<PodActionList> {
    val app = LocalContext.current.applicationContext as TalosApp
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val cluster = config?.activeContext
    val state by produceState<UiState<PodActionList>>(UiState.Loading, ref, client, attempt, cluster) {
        value = UiState.Loading
        value = cancellableCatching { app.kubeRepository.podActions(ref.namespace, ref.name, ref.pod, client) }
            .fold(onSuccess = { UiState.Loaded(it) }, onFailure = { UiState.Failed(it.uiText()) })
    }
    return state
}

/** The label of [id]: Pin or Unpin as it stands, the logs backend by its name. */
@Composable
internal fun podActionText(id: PodActionId, pinned: Boolean): String {
    val backend = rememberLogsBackend()
    return when {
        id == PodActionId.PIN && pinned -> stringResource(R.string.pin_remove)
        id == PodActionId.LOG_SEARCH && backend != null -> openInLogsBackendLabel(backend)
        else -> podActionLook.label(id)
    }
}

/** Why [item] is disabled: what RBAC refused, or that the pod is terminating; null when it is enabled. */
@Composable
internal fun podActionReason(item: PodActionItem): String? = when {
    item.enabled -> null
    item.denied != null -> item.denied.denialText().asString()
    item.why == POD_WHY_TERMINATING -> stringResource(R.string.pod_action_terminating)
    else -> null
}

/** The core's reason for a Delete disabled while the pod terminates. */
internal const val POD_WHY_TERMINATING = "terminating"

/**
 * The pod actions menu: the pod's name, then the whole catalogue in the core's order, a divider
 * between its groups (observe, act, navigate, share, danger). A refused action is listed dimmed,
 * with the reason. Read when it opens, with the row's pod so the core does not read it again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PodActionsMenu(ref: PodRef, client: PodActionsClient, runner: PodActionRunner, actions: PodActions, onDismiss: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    val state = rememberPodActionList(ref, client, attempt)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Text(
                ref.name,
                style = MaterialTheme.typography.titleMedium,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Text(
                stringResource(R.string.pod_actions_title) + "  ·  " + ref.namespace,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            when (val s = state) {
                UiState.Loading -> LoadingBox(Modifier.heightIn(min = 160.dp), style = SkeletonStyle.TEXT)
                is UiState.Failed -> ErrorBox(s.message, { attempt++ }, Modifier.heightIn(min = 160.dp))
                is UiState.Loaded -> PodActionGroups(s.data, ref) { item ->
                    onDismiss()
                    val pod = s.data.pod ?: ref.known
                    runner.run(item, pod, onSheet = { mode -> actions.open(pod.namespace, pod.name, s.data.pod ?: ref.pod, mode) })
                }
            }
        }
    }
}

@Composable
private fun PodActionGroups(list: PodActionList, ref: PodRef, onRun: (PodActionItem) -> Unit) {
    val pins = rememberClusterPins()
    val pinned = pins?.isPinned(ShareTarget.pod(ref.namespace, ref.name)) == true
    Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
        groupedPodActions(list.actions).forEachIndexed { i, group ->
            if (i > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
            group.forEach { item -> item.action?.let { id -> PodActionLine(item, id, pinned, onRun) } }
        }
    }
}

@Composable
private fun PodActionLine(item: PodActionItem, id: PodActionId, pinned: Boolean, onRun: (PodActionItem) -> Unit) {
    val dimmed = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    val color = when {
        !item.enabled -> dimmed
        item.destructive -> MaterialTheme.colorScheme.error
        else -> Color.Unspecified
    }
    val label = podActionText(id, pinned)
    val reason = podActionReason(item)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = item.enabled, role = Role.Button) { onRun(item) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(podActionLook.icon(id), contentDescription = null, tint = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else color)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
            reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
