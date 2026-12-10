package name.levis.ichor.ui.nav

import androidx.navigation.NavHostController
import name.levis.ichor.model.ShareTarget
import name.levis.ichor.model.kubeFocus

/**
 * Opens pod [name] of [namespace] from outside the screens (a share link, a pin, a search
 * result, an alert): the Kubernetes screen's Pods tab, scoped to its namespace, searched for its
 * name, its pod sheet open. A pod named on a screen opens its sheet in place instead
 * ([name.levis.ichor.ui.pod.podTarget]).
 */
fun NavHostController.openPod(namespace: String, name: String) {
    ShareTarget.pod(namespace, name).kubeFocus?.let { navigate(Routes.workloads(it)) }
}
