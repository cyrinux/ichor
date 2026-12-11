package name.levis.ichor.ui.overview

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.security.AuthResult
import name.levis.ichor.security.authenticate
import name.levis.ichor.security.findFragmentActivity
import name.levis.ichor.ui.UiText
import name.levis.ichor.ui.components.writeText
import name.levis.ichor.ui.uiText

/**
 * "Export kubeconfig…" of the cluster title menu: the admin kubeconfig of the Talos cluster on
 * screen (os:admin), or the stored one of a cluster added from a kubeconfig, to a file the user
 * picks, after the app lock when it is on. [contextName] names the file; [onMessage] gets
 * "saved" or why it failed. The kubeconfig is a credential: it only goes to the chosen file.
 *
 * Remember it where it outlives the menu: a launcher registered inside a closed DropdownMenu is gone.
 */
@Composable
fun rememberKubeconfigExport(contextName: String, onMessage: (UiText) -> Unit): () -> Unit {
    val context = LocalContext.current
    val app = context.applicationContext as TalosApp
    val scope = rememberCoroutineScope()
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/yaml")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val kubeconfig = app.talosRepository.kubeconfig()
                withContext(Dispatchers.IO) { writeText(context, uri, kubeconfig, R.string.settings_kube_open_failed) }
            }.fold(
                onSuccess = { onMessage(UiText.Res(R.string.settings_kube_saved)) },
                onFailure = { onMessage(it.uiText()) },
            )
        }
    }
    val fileName = "kubeconfig-$contextName.yaml"
    val authTitle = stringResource(R.string.settings_kube_auth)
    return export@{
        val activity = context.findFragmentActivity()
        if (!app.appLock.enabled.value || activity == null) {
            saver.launch(fileName)
            return@export
        }
        scope.launch {
            when (val auth = authenticate(activity, authTitle)) {
                AuthResult.Success -> saver.launch(fileName)
                is AuthResult.Failure -> onMessage(UiText.Raw(auth.message))
            }
        }
    }
}
