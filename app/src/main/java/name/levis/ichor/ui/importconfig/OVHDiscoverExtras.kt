package name.levis.ichor.ui.importconfig

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.data.CloudProviderStore
import name.levis.ichor.data.TalosJson
import name.levis.ichor.model.OVHCredential
import name.levis.ichor.model.OVH_CLIENT_ID
import name.levis.ichor.model.OVH_CLIENT_SECRET
import name.levis.ichor.model.OVH_ENDPOINT
import name.levis.ichor.model.OVH_PROJECTS
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.copyToClipboard
import name.levis.ichor.ui.design.IchorAlertDialog
import name.levis.ichor.ui.design.IchorButton
import name.levis.ichor.ui.design.IchorOutlinedButton
import name.levis.ichor.ui.design.IchorTextButton

/**
 * The OVHcloud part of the discovery form: one tap fills it from a service account stored for
 * "Create at OVHcloud" (the secret is never shown), the read-only IAM policy to give the
 * account, and what the imported kubeconfig is (the cluster's admin certificate).
 */
@Composable
internal fun OVHDiscoverExtras(values: Map<String, String>, enabled: Boolean, onValue: (String, String) -> Unit) {
    val app = LocalContext.current.applicationContext as TalosApp
    val scope = rememberCoroutineScope()
    var stored by remember { mutableStateOf(emptyList<String>()) }
    var policy by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        stored = withContext(Dispatchers.IO) { app.cloudProviderStore.projects(CloudProviderStore.OVH) }
    }
    stored.forEach { label ->
        IchorOutlinedButton(
            onClick = {
                scope.launch {
                    val json = withContext(Dispatchers.IO) { app.cloudProviderStore.token(CloudProviderStore.OVH, label) }
                    val credential = runCatching { TalosJson.decodeFromString(OVHCredential.serializer(), json) }.getOrNull() ?: return@launch
                    onValue(OVH_ENDPOINT, credential.endpoint)
                    onValue(OVH_CLIENT_ID, credential.clientId)
                    onValue(OVH_CLIENT_SECRET, credential.clientSecret)
                }
            },
            enabled = enabled,
        ) { Text(stringResource(R.string.kube_discover_ovh_use_stored, label)) }
    }
    IchorTextButton(
        onClick = {
            scope.launch {
                val project = values[OVH_PROJECTS].orEmpty().split(',', ' ').firstOrNull { it.isNotBlank() }.orEmpty()
                policy = app.kubeAuthRepository.ovhKubePolicy(values[OVH_ENDPOINT].orEmpty().trim(), project)
            }
        },
    ) { Text(stringResource(R.string.kube_discover_ovh_show_policy)) }
    MutedText(stringResource(R.string.kube_discover_ovh_admin_caption))
    policy?.let { text -> OVHPolicyDialog(text, onDismiss = { policy = null }) }
}

/** The read-only policy, to read and copy. */
@Composable
private fun OVHPolicyDialog(policy: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val copyTitle = stringResource(R.string.ovh_copy_policy)
    IchorAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.kube_discover_ovh_show_policy)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MutedText(stringResource(R.string.kube_discover_ovh_policy_hint))
                Text(policy, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { IchorButton(onClick = { copyToClipboard(context, copyTitle, policy) }) { Text(copyTitle) } },
        dismissButton = { IchorOutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
    )
}
