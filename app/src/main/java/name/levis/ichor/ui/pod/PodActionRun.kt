package name.levis.ichor.ui.pod

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.model.KubeObjectRef
import name.levis.ichor.model.KubePod
import name.levis.ichor.model.Pins
import name.levis.ichor.model.PodActionId
import name.levis.ichor.model.PodActionItem
import name.levis.ichor.model.ShareTarget
import name.levis.ichor.model.kubeFocus
import name.levis.ichor.ui.components.copyToClipboard
import name.levis.ichor.ui.kubebrowser.KubeLinks
import name.levis.ichor.ui.logsearch.rememberLogsBackend
import name.levis.ichor.ui.share.rememberAddToHome
import name.levis.ichor.ui.share.rememberClusterPins
import name.levis.ichor.ui.share.rememberShareLink

/**
 * Where the pod actions that leave the sheet lead, built by the navigation: [links] (YAML,
 * port-forward, shell, log search), the live flows narrowed to a pod, a workload (its kind,
 * namespace, name) and a node by its Kubernetes name.
 */
class PodNavigation(
    val links: KubeLinks,
    val onFlows: (namespace: String, pod: String) -> Unit,
    val onWorkload: (kind: String, namespace: String, name: String) -> Unit,
    val onNode: (name: String) -> Unit,
)

/** Where a workload target leads: the Kubernetes screen's Workloads tab, focused on it. */
fun workloadFocus(kind: String, namespace: String, name: String) = ShareTarget.workload(kind, namespace, name).kubeFocus

/**
 * Runs a pod's actions: the one place mapping each [PodActionId] to what the app has. [leave]
 * closes every sheet before running a navigation (a screen pushed under an open sheet shows
 * behind it). [logSearchQuery] is the logs backend's query for a pod, null without a backend.
 */
class PodActionRunner(
    private val navigation: PodNavigation,
    private val leave: (go: () -> Unit) -> Unit,
    private val pin: (ShareTarget, String) -> Unit,
    private val share: (ShareTarget) -> Unit,
    private val addToHome: (ShareTarget, String) -> Unit,
    private val copyName: (String) -> Unit,
    private val logSearchQuery: (namespace: String, pod: String) -> String?,
    private val confirmDelete: (KubePod) -> Unit,
) {
    /**
     * Runs [item] on [pod]; [onSheet] switches the pod sheet's content (or opens the sheet, from
     * the menu); [container] is the one picked in the sheet, for the shell. A disabled item does nothing.
     */
    fun run(item: PodActionItem, pod: KubePod, onSheet: (PodSheetMode) -> Unit, container: String = "") {
        val id = item.action ?: return
        if (!item.enabled) return
        val ns = pod.namespace
        val name = pod.name
        val target = ShareTarget.pod(ns, name)
        val links = navigation.links
        // No else: an action added to the catalogue fails to compile until it is handled here.
        when (id) {
            PodActionId.LOGS -> onSheet(PodSheetMode.LOGS)
            PodActionId.PREVIOUS_LOGS -> onSheet(PodSheetMode.PREVIOUS_LOGS)
            PodActionId.EVENTS -> onSheet(PodSheetMode.EVENTS)
            PodActionId.EXPLAIN -> onSheet(PodSheetMode.EXPLAIN)
            PodActionId.LOG_SEARCH -> logSearchQuery(ns, name)?.let { q -> leave { links.onLogSearch(q) } }
            PodActionId.LIVE_FLOWS -> leave { navigation.onFlows(ns, name) }
            PodActionId.SHELL -> leave { links.onShell(ns, name, container) }
            PodActionId.PORT_FORWARD -> leave { links.onPortForward(ns, name) }
            PodActionId.YAML -> leave { links.onObject(KubeObjectRef.pod(ns, name)) }
            PodActionId.OPEN_OWNER -> item.target?.let { t -> leave { navigation.onWorkload(t.kind, t.namespace, t.name) } }
            PodActionId.OPEN_NODE -> item.target?.let { t -> leave { navigation.onNode(t.name) } }
            PodActionId.PIN -> pin(target, name)
            PodActionId.SHARE -> share(target)
            PodActionId.COPY_NAME -> copyName(name)
            PodActionId.ADD_TO_HOME -> addToHome(target, name)
            PodActionId.DELETE -> confirmDelete(pod)
        }
    }
}

/** The runner of [actions]' pods, with the share, pin, clipboard and logs backend of the cluster on screen. */
@Composable
internal fun rememberPodActionRunner(actions: PodActions, navigation: PodNavigation): PodActionRunner {
    val context = LocalContext.current
    val app = context.applicationContext as TalosApp
    val pins = rememberClusterPins()
    val share = rememberShareLink()
    val addToHome = rememberAddToHome()
    val backend = rememberLogsBackend()
    val pinLimit = stringResource(R.string.pin_limit, Pins.MAX)
    return remember(actions, navigation, pins, share, addToHome, backend, pinLimit) {
        PodActionRunner(
            navigation = navigation,
            leave = { go ->
                actions.closeAll()
                go()
            },
            pin = { target, label ->
                if (pins?.toggle(target, label) == false) {
                    Toast.makeText(context, pinLimit, Toast.LENGTH_LONG).show()
                }
            },
            share = share,
            addToHome = { target, label -> addToHome?.invoke(target, label) },
            copyName = { name ->
                copyToClipboard(context, name, name)
                Toast.makeText(context, R.string.kb_copied, Toast.LENGTH_SHORT).show()
            },
            logSearchQuery = { ns, pod -> backend?.let { app.logsBackendRepository.podQuery(it.kind, ns, pod) } },
            confirmDelete = actions::delete,
        )
    }
}
