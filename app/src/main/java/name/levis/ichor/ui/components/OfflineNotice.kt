package name.levis.ichor.ui.components

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.SignalWifi0Bar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import name.levis.ichor.R
import name.levis.ichor.data.NetStatus
import name.levis.ichor.ui.theme.LocalStatusColors

/** Whether this phone has a network at all, provided at the root so a failed read can say "you are offline". */
val LocalNetStatus = staticCompositionLocalOf<NetStatus> { NetStatus.Online }

/** Whether the phone's traffic goes through a VPN, provided at the root: an unreachable cluster then means the VPN. */
val LocalVpnUp = staticCompositionLocalOf { false }

@Composable
fun OfflineBox(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    NoticeBox(
        icon = { Icon(Icons.Outlined.SignalWifi0Bar, contentDescription = null, tint = LocalStatusColors.current.warn, modifier = Modifier.size(40.dp)) },
        title = stringResource(R.string.common_offline_title),
        body = stringResource(R.string.common_offline_body),
        onRetry = onRetry,
        modifier = modifier,
    )
}

/** A VPN is up but nothing underneath it carries traffic (airplane mode + Tailscale). */
@Composable
fun VpnDownBox(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    NoticeBox(
        icon = { Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = LocalStatusColors.current.warn, modifier = Modifier.size(40.dp)) },
        title = stringResource(R.string.common_vpn_down_title),
        body = stringResource(R.string.common_vpn_down_body),
        onRetry = onRetry,
        modifier = modifier,
    )
}

/** The phone has a network, but nothing answered the cluster: off its VPN, another LAN, dead endpoints. */
@Composable
fun UnreachableBox(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    NoticeBox(
        icon = { Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = LocalStatusColors.current.warn, modifier = Modifier.size(40.dp)) },
        title = stringResource(R.string.common_unreachable_title),
        body = stringResource(R.string.common_unreachable_body),
        onRetry = onRetry,
        modifier = modifier,
    )
}

@Composable
private fun NoticeBox(
    icon: @Composable () -> Unit,
    title: String,
    body: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        icon()
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { RetryButton(onRetry) }
    }
}

/**
 * The bar under the top bar while the phone has no network (or one that is not validated yet):
 * one word for the whole app instead of a cluster failure on every screen.
 */
@Composable
fun OfflineBanner(status: NetStatus, modifier: Modifier = Modifier) {
    val text = when (status) {
        is NetStatus.Offline -> stringResource(R.string.common_offline_banner)
        NetStatus.Unverified -> stringResource(R.string.common_offline_banner_unverified)
        is NetStatus.VpnOnly -> stringResource(R.string.common_vpn_down_banner)
        NetStatus.Online -> return
    }
    val tint = LocalStatusColors.current.warn
    Surface(color = tint.copy(alpha = 0.18f), modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.SignalWifi0Bar, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** The system's network settings, for the banner's tap. */
internal fun openNetworkSettings(context: Context) {
    runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)) }
}
