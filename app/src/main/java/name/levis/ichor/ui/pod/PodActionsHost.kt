package name.levis.ichor.ui.pod

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import name.levis.ichor.R
import name.levis.ichor.model.KubePod
import name.levis.ichor.ui.app
import name.levis.ichor.ui.components.ConfirmDialog
import name.levis.ichor.ui.factory
import name.levis.ichor.ui.kubebrowser.LocalKubeLinks

/**
 * The one pod component, composed once around the screens: it provides [LocalPodActions] to
 * every pod surface and shows, above whatever is open, the pod sheet, the pod actions menu and
 * the delete confirmation. Deletions run here; a toast tells each outcome and a list showing
 * the pod reads again on [PodActions.deleted]. [navigation] is where the actions leading away go.
 */
@Composable
fun PodActionsHost(navigation: PodNavigation, content: @Composable () -> Unit) {
    val vm: PodActionsViewModel = viewModel(key = "pod-actions", factory = factory { PodActionsViewModel(app.kubeRepository) })
    val actions = remember(vm) { PodActions(vm) }
    CompositionLocalProvider(LocalPodActions provides actions, LocalKubeLinks provides navigation.links) {
        content()
        val runner = rememberPodActionRunner(actions, navigation)
        val client = rememberPodActionsClient()
        actions.sheet?.let { open -> PodSheet(open, client, runner, onDismiss = actions::closeSheet) }
        actions.menu?.let { ref -> PodActionsMenu(ref, client, runner, actions, onDismiss = actions::closeMenu) }
        actions.confirm?.let { pod ->
            DeleteConfirmDialog(pod, onConfirm = { actions.confirmDelete(pod) }, onDismiss = actions::cancelDelete)
        }
    }
    DeletionOutcomes(actions)
}

/** A toast per deletion outcome; a deleted pod's sheet and menu close. */
@Composable
private fun DeletionOutcomes(actions: PodActions) {
    val context = LocalContext.current
    val resources = LocalResources.current
    LaunchedEffect(actions, resources) {
        actions.results.collect { r ->
            val text = r.error?.resolve(context)?.let { resources.getString(R.string.pods_delete_failed, r.pod.name, it) }
                ?: resources.getString(R.string.pods_delete_done, r.pod.name)
            Toast.makeText(context, text, if (r.error == null) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(actions) { actions.deleted.collect { actions.forget(it) } }
}

/** Refreshes a pod list ([refresh]) each time a pod is deleted through the pod component. */
@Composable
fun RefreshOnPodDeleted(refresh: () -> Unit) {
    val actions = LocalPodActions.current ?: return
    val current by rememberUpdatedState(refresh)
    LaunchedEffect(actions) { actions.deleted.collect { current() } }
}

/**
 * Closes [onDismiss] (a sheet listing pods, such as a workload's) whenever one of its pods'
 * actions navigates away: a screen pushed under an open sheet would show behind it.
 */
@Composable
fun ClosesOnPodNavigation(onDismiss: () -> Unit) {
    val actions = LocalPodActions.current ?: return
    val current by rememberUpdatedState(onDismiss)
    DisposableEffect(actions) {
        val stop = actions.closeOnNavigate { current() }
        onDispose { stop() }
    }
}

@Composable
private fun DeleteConfirmDialog(pod: KubePod, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.pods_delete_title, pod.name),
        text = when {
            pod.owner.isNotEmpty() -> stringResource(R.string.pods_delete_text_owned, pod.namespace, pod.owner)
            // Known only by its name (a network map box): whether a controller owns it is not known here.
            pod.status.isEmpty() -> stringResource(R.string.pods_delete_text_unknown, pod.namespace)
            else -> stringResource(R.string.pods_delete_text_bare, pod.namespace)
        },
        confirm = stringResource(R.string.pods_delete_confirm),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        destructive = true,
    )
}
