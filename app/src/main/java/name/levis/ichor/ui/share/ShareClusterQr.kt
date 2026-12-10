package name.levis.ichor.ui.share

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.data.NoConfigException
import name.levis.ichor.data.clusterShareCodes
import name.levis.ichor.model.ContextSummary
import name.levis.ichor.model.isKube
import name.levis.ichor.security.AuthResult
import name.levis.ichor.security.SecureWhile
import name.levis.ichor.security.authenticate
import name.levis.ichor.security.findFragmentActivity
import name.levis.ichor.ui.UiText
import name.levis.ichor.ui.asString
import name.levis.ichor.ui.components.ConfirmDialog
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.SpinnerBox
import name.levis.ichor.ui.design.IchorIconButton
import name.levis.ichor.ui.design.IchorTextButton
import name.levis.ichor.ui.issueconfig.QrCode
import name.levis.ichor.ui.theme.LocalStatusColors
import name.levis.ichor.ui.uiText

/** How long each code of a several-code set stays on screen before the next. */
private const val PART_INTERVAL_MS = 1_500L

/**
 * The Clusters list's "Share as QR code" for [cluster]: a warning first, then, with the app lock
 * on, the owner's fingerprint or PIN, then the cluster as QR codes a friend scans with Ichor
 * (Import → QR code). [label] is how the cluster is called on screen. Cancelling the warning,
 * a failed authentication or closing the codes calls [onDone].
 */
@Composable
fun ShareClusterQrFlow(cluster: ContextSummary, label: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val appLock = (context.applicationContext as TalosApp).appLock
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(true) }
    var showing by remember { mutableStateOf(false) }
    val authTitle = stringResource(R.string.share_qr_auth)

    fun show() {
        confirming = false
        val activity = context.findFragmentActivity()
        if (!appLock.enabled.value || activity == null) {
            showing = true
            return
        }
        scope.launch {
            when (val auth = authenticate(activity, authTitle)) {
                AuthResult.Success -> showing = true
                is AuthResult.Failure -> {
                    // No row to print it under: the menu that opened this is gone.
                    Toast.makeText(context, auth.message, Toast.LENGTH_LONG).show()
                    onDone()
                }
            }
        }
    }

    if (confirming) {
        // A Talos cluster can get the friend a certificate of their own instead (Issue a config).
        val warning = stringResource(if (cluster.isKube) R.string.share_qr_warning_kube else R.string.share_qr_warning_talos, label)
        ConfirmDialog(
            title = stringResource(R.string.share_qr_open),
            text = warning,
            confirm = stringResource(R.string.share_qr_show),
            onConfirm = ::show,
            onDismiss = onDone,
        )
    }
    if (showing) ShareClusterQrDialog(cluster.name, label, onDone)
}

/** The Clusters list's row menu item that opens [ShareClusterQrFlow]. */
@Composable
internal fun ShareQrMenuItem(onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.clusters_menu_share_qr)) },
        leadingIcon = { Icon(Icons.Outlined.QrCode2, contentDescription = null) },
        onClick = onClick,
    )
}

private sealed interface ShareCodes {
    data object Loading : ShareCodes
    class Ready(val codes: List<String>) : ShareCodes {
        override fun toString() = "Ready(${codes.size})" // never the codes
    }
    data class Failed(val message: UiText) : ShareCodes
}

/** Full screen, screenshots blocked and the screen kept on while the friend scans. */
@Composable
private fun ShareClusterQrDialog(contextName: String, label: String, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as TalosApp
    val codes by produceState<ShareCodes>(ShareCodes.Loading, contextName) {
        value = try {
            val stored = app.configRepository.config.value ?: throw NoConfigException()
            ShareCodes.Ready(withContext(Dispatchers.Default) { clusterShareCodes(stored, contextName) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ShareCodes.Failed(e.uiText())
        }
    }
    SecureWhile(true)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        val view = LocalView.current
        DisposableEffect(view) {
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IchorIconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.common_close))
                    }
                }
                when (val c = codes) {
                    ShareCodes.Loading -> SpinnerBox(Modifier.fillMaxWidth())
                    is ShareCodes.Failed -> Text(c.message.asString(), color = LocalStatusColors.current.bad)
                    is ShareCodes.Ready -> QrCarousel(c.codes)
                }
                MutedText(stringResource(R.string.share_qr_hint))
                IchorTextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
            }
        }
    }
}

/** One code, or a set shown one after the other (the scanner collects them in any order). */
@Composable
private fun QrCarousel(codes: List<String>) {
    var index by remember(codes) { mutableIntStateOf(0) }
    var playing by remember(codes) { mutableStateOf(true) }
    val many = codes.size > 1
    if (many && playing) {
        LaunchedEffect(index) {
            delay(PART_INTERVAL_MS)
            index = (index + 1) % codes.size
        }
    }
    QrCode(
        text = codes[index],
        contentDescription = stringResource(R.string.share_qr_description),
        onTooLarge = { Text(stringResource(R.string.share_qr_too_large), color = LocalStatusColors.current.bad) },
    )
    if (!many) return
    Text(stringResource(R.string.share_qr_part, index + 1, codes.size), style = MaterialTheme.typography.titleMedium)
    Row(verticalAlignment = Alignment.CenterVertically) {
        IchorIconButton(onClick = { index = (index - 1 + codes.size) % codes.size }) {
            Icon(Icons.Outlined.ChevronLeft, contentDescription = stringResource(R.string.share_qr_previous))
        }
        IchorIconButton(onClick = { playing = !playing }) {
            Icon(
                if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                contentDescription = stringResource(if (playing) R.string.share_qr_pause else R.string.share_qr_play),
            )
        }
        IchorIconButton(onClick = { index = (index + 1) % codes.size }) {
            Icon(Icons.Outlined.ChevronRight, contentDescription = stringResource(R.string.share_qr_next))
        }
    }
    MutedText(stringResource(R.string.share_qr_parts_hint, codes.size))
}
