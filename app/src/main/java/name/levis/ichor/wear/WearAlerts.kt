package name.levis.ichor.wear

import android.content.Context
import name.levis.ichor.BuildConfig
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.i18n.AppLocale
import name.levis.ichor.monitor.Alert
import name.levis.ichor.monitor.AlertKind
import name.levis.ichor.monitor.ClusterSnapshot
import name.levis.ichor.monitor.MonitorState
import name.levis.ichor.monitor.alertTitle
import name.levis.ichor.monitor.firingAlerts
import name.levis.ichor.widget.WEAR_MAX_ALERTS
import name.levis.ichor.widget.WearAlert
import name.levis.ichor.widget.WearPayload
import name.levis.ichor.widget.wearNodeName
import name.levis.ichor.widget.widgetLabel
import java.security.MessageDigest

/** A repeating alert the watch may acknowledge: [fingerprint] is its cluster's. */
data class RepeatingAlert(val fingerprint: String, val snapshot: ClusterSnapshot, val alert: Alert) {
    val id: String get() = wearAlertId(fingerprint, alert.key)
}

/**
 * The alerts of [state] that go to the watch: still firing, posted again by the rules until
 * acknowledged ([ClusterSnapshot.repeating]) and not [acknowledged] (fingerprint, key) yet; the
 * clusters in label order ([label]), at most [max].
 */
fun repeatingAlertsOf(
    state: MonitorState,
    acknowledged: (cluster: String, key: String) -> Boolean,
    label: (ClusterSnapshot) -> String,
    max: Int = WEAR_MAX_ALERTS,
): List<RepeatingAlert> =
    state.clusters.values
        .filter { it.fingerprint.isNotBlank() && it.repeating.isNotEmpty() }
        .sortedBy(label)
        .flatMap { s ->
            firingAlerts(s)
                .filter { it.key in s.repeating && !acknowledged(s.fingerprint, it.key) }
                .map { RepeatingAlert(s.fingerprint, s, it) }
        }
        .take(max)

/** The watch's handle on an alert: never the key itself, which may name a node's address. */
fun wearAlertId(fingerprint: String, key: String): String =
    MessageDigest.getInstance("SHA-256").digest("$fingerprint|$key".toByteArray())
        .take(ID_BYTES).joinToString("") { "%02x".format(it) }

private const val ID_BYTES = 12

/**
 * What the watch gets, with the repeating alerts while the Play build's Ichor Plus is active (none
 * otherwise, and the watch then offers nothing). Labels follow the clusters' (masked in screenshot
 * mode); a title is the notification's (which Wear OS mirrors anyway) with a node's short name and
 * never its address, and a plain one in screenshot mode or behind the app lock (whose
 * notifications hide on the lock screen).
 */
fun wearPayloadOf(app: TalosApp): WearPayload {
    val stored = app.configRepository.config.value
    val state = app.monitorStore.state.value
    val names = app.clusterNames.names.value
    val masked = app.uiPreferences.privacyMask.value.enabled
    val plus = BuildConfig.PLUS && app.plusStore.entitled.value
    val alerts = if (plus) repeatingAlertsOf(state, app.alertAcks::isAcknowledged, { widgetLabel(it, names, masked) }) else emptyList()
    val plain = masked || app.appLock.enabled.value
    val res by lazy { AppLocale.wrap(app) }
    val repeating = alerts.map { WearAlert(it.id, widgetLabel(it.snapshot, names, masked), watchTitle(res, it.alert, plain)) }
    return wearPayload(state, stored?.summary, stored?.activeContext, names, masked)
        .copy(plus = plus, repeating = repeating)
}

private val NODE_KINDS = setOf(AlertKind.NODE_NOT_READY, AlertKind.NODE_UNREACHABLE)

/** Kinds whose title names nothing (a fixed text): safe on the watch as they are. */
private val FIXED_TITLE_KINDS = setOf(
    AlertKind.ETCD_ALARM,
    AlertKind.CERT_EXPIRING,
    AlertKind.CERT_EXPIRED,
    AlertKind.KUBECONFIG_EXPIRING,
    AlertKind.KUBECONFIG_EXPIRED,
)

/**
 * [alert] as its title may go to the watch: a node's with its short host name, a fixed-title one
 * as it is; null for the plain title ([plain], a node named by an address, and every other kind,
 * whose titles can carry a full host name or a plugin's free text).
 */
fun watchTitleAlert(alert: Alert, plain: Boolean): Alert? = when {
    plain -> null
    alert.kind in FIXED_TITLE_KINDS -> alert
    alert.kind in NODE_KINDS -> wearNodeName(alert.subject, masked = false).takeIf { it.isNotEmpty() }?.let { alert.copy(subject = it) }
    else -> null
}

private fun watchTitle(context: Context, alert: Alert, plain: Boolean): String =
    watchTitleAlert(alert, plain)?.let { alertTitle(context, it) } ?: context.getString(R.string.wear_alert_generic)
