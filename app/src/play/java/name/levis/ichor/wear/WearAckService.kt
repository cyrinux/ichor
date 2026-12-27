package name.levis.ichor.wear

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import name.levis.ichor.TalosApp
import name.levis.ichor.perksOn
import name.levis.ichor.monitor.acknowledgeAlert
import name.levis.ichor.widget.WEAR_ACK_PATH

/**
 * The watch's Acknowledge on a repeating alert (Ichor Plus): only from the paired watch app (the
 * Data Layer only links apps of the same package and signature), only while subscribed, and only
 * for an alert the phone still lists as repeating; then it is acknowledged as from its
 * notification. A local write: nothing is sent to the cluster.
 */
class WearAckService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WEAR_ACK_PATH) return
        val app = application as TalosApp
        if (!app.perksOn()) return
        val id = event.data.decodeToString()
        val alert = repeatingAlertsOf(app.monitorStore.state.value, app.alertAcks::isAcknowledged, { it.context }, max = Int.MAX_VALUE)
            .firstOrNull { it.id == id } ?: return
        acknowledgeAlert(app, alert.fingerprint, alert.alert.key)
    }
}
