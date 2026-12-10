package name.levis.ichor.ui.pod

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.flow.MutableStateFlow
import name.levis.ichor.R
import name.levis.ichor.model.KubeAction
import name.levis.ichor.model.KubePod
import name.levis.ichor.ui.components.QuickActionRow
import name.levis.ichor.ui.components.RowAction
import name.levis.ichor.ui.components.denialReason
import name.levis.ichor.ui.components.rememberKubeDenial

/** What a pod row's More button and long press do: the pod actions menu. */
fun interface PodRowMenu {
    fun open()
}

/**
 * A pod list row on the pod component: a tap opens the pod sheet, a long press and the More
 * button the pod actions menu (the whole catalogue), a swipe right the logs, a swipe left Delete
 * with its confirmation, dimmed when the account may not delete pods there (the namespace's
 * can-I, no catalogue read per row). TalkBack gets Logs, Delete and Actions. [background] is
 * the colour the row is drawn on, so the swipe's colour shows only beside it.
 */
@Composable
fun PodListRow(pod: KubePod, background: Color, content: @Composable (deleting: Boolean, menu: PodRowMenu) -> Unit) {
    val actions = LocalPodActions.current
    val deleting = rememberPodDeleting(pod)
    val denial = rememberKubeDenial(KubeAction.DELETE_POD, pod.namespace)
    val menu = PodRowMenu { actions?.menu(pod.namespace, pod.name, pod) }
    val logs = RowAction(Icons.AutoMirrored.Outlined.Article, stringResource(R.string.row_logs), { actions?.logs(pod.namespace, pod.name, pod) })
    val delete = RowAction(
        Icons.Outlined.Delete,
        stringResource(R.string.common_delete),
        { actions?.delete(pod) },
        enabled = !deleting && pod.status != TERMINATING && denial == null,
        disabledReason = denial.denialReason(),
        destructive = true,
    )
    val more = RowAction(Icons.Outlined.MoreVert, stringResource(R.string.row_actions), menu::open)
    QuickActionRow(
        leading = logs,
        trailing = delete,
        menu = listOf(more),
        onClick = { actions?.open(pod.namespace, pod.name, pod) },
        onClickLabel = stringResource(R.string.pod_open),
        menuHeader = pod.name,
        onLongClick = menu::open,
    ) {
        Box(Modifier.background(background)) { content(deleting, menu) }
    }
}

/** Whether [pod]'s deletion is in flight. */
@Composable
private fun rememberPodDeleting(pod: KubePod): Boolean {
    val actions = LocalPodActions.current
    val deleting: State<Set<String>> = (actions?.deleting ?: remember { MutableStateFlow(emptySet<String>()) }).collectAsState()
    return pod.key in deleting.value
}

/** The status `kubectl get pods` shows while a pod goes away. */
private const val TERMINATING = "Terminating"
