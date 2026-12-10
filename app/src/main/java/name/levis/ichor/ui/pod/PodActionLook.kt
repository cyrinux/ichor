package name.levis.ichor.ui.pod

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.automirrored.outlined.AddToHomeScreen
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Stream
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import name.levis.ichor.R
import name.levis.ichor.model.PodActionId
import name.levis.ichor.model.PodActionItem
import name.levis.ichor.ui.components.ActionLook

/** What the pod sheet shows: its log, the previous run's, its events, or Explain with AI over it. */
enum class PodSheetMode { LOGS, PREVIOUS_LOGS, EVENTS, EXPLAIN }

/** The icon of pod action [id]. */
fun podActionIcon(id: PodActionId): ImageVector = when (id) {
    PodActionId.LOGS -> Icons.AutoMirrored.Outlined.Article
    PodActionId.PREVIOUS_LOGS -> Icons.Outlined.History
    PodActionId.EVENTS -> Icons.Outlined.Event
    PodActionId.EXPLAIN -> Icons.Outlined.AutoAwesome
    PodActionId.LOG_SEARCH -> Icons.AutoMirrored.Outlined.ManageSearch
    PodActionId.LIVE_FLOWS -> Icons.Outlined.Stream
    PodActionId.SHELL -> Icons.Outlined.Terminal
    PodActionId.PORT_FORWARD -> Icons.Outlined.SettingsEthernet
    PodActionId.YAML -> Icons.Outlined.Code
    PodActionId.OPEN_OWNER -> Icons.Outlined.AccountTree
    PodActionId.OPEN_NODE -> Icons.Outlined.Dns
    PodActionId.PIN -> Icons.Outlined.PushPin
    PodActionId.SHARE -> Icons.Outlined.Share
    PodActionId.COPY_NAME -> Icons.Outlined.ContentCopy
    PodActionId.ADD_TO_HOME -> Icons.AutoMirrored.Outlined.AddToHomeScreen
    PodActionId.DELETE -> Icons.Outlined.Delete
}

/** The label of pod action [id]; Pin and Open in the logs backend are refined where shown (pinned, the backend's name). */
@StringRes
fun podActionLabel(id: PodActionId): Int = when (id) {
    PodActionId.LOGS -> R.string.row_logs
    PodActionId.PREVIOUS_LOGS -> R.string.pod_logs_previous
    PodActionId.EVENTS -> R.string.kube_events_title
    PodActionId.EXPLAIN -> R.string.ai_health_explain
    PodActionId.LOG_SEARCH -> R.string.log_search_title
    PodActionId.LIVE_FLOWS -> R.string.flows_title
    PodActionId.SHELL -> R.string.pod_shell_title
    PodActionId.PORT_FORWARD -> R.string.kb_forward_title
    PodActionId.YAML -> R.string.kb_tab_yaml
    PodActionId.OPEN_OWNER -> R.string.pod_action_open_workload
    PodActionId.OPEN_NODE -> R.string.pod_action_open_node
    PodActionId.PIN -> R.string.pin_add
    PodActionId.SHARE -> R.string.share_link
    PodActionId.COPY_NAME -> R.string.pod_action_copy_name
    PodActionId.ADD_TO_HOME -> R.string.shortcut_add_home
    PodActionId.DELETE -> R.string.common_delete
}

/** How a pod's actions look, in its actions menu and its sheet. */
val podActionLook = ActionLook<PodActionId>(::podActionIcon) { stringResource(podActionLabel(it)) }

/** [actions] cut into their groups (observe, act, navigate, share, danger), in the core's order: a divider goes between two. */
fun groupedPodActions(actions: List<PodActionItem>): List<List<PodActionItem>> =
    actions.fold(emptyList<List<PodActionItem>>()) { groups, item ->
        val last = groups.lastOrNull()
        if (last != null && last.first().group == item.group) groups.dropLast(1) + listOf(last + item) else groups + listOf(listOf(item))
    }
