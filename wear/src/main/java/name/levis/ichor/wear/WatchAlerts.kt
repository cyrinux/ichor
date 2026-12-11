package name.levis.ichor.wear

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import name.levis.ichor.widget.WEAR_ACK_PATH
import name.levis.ichor.widget.WearAlert
import name.levis.ichor.widget.WearPayload
import java.util.concurrent.TimeUnit

/**
 * The repeating alerts the watch offers to acknowledge: none without the phone's Ichor Plus, and
 * none of the [sent] ones (acknowledged here, the phone's next payload drops them).
 */
fun watchAlerts(payload: WearPayload?, sent: Set<String>): List<WearAlert> =
    if (payload?.plus == true) payload.repeating.filter { it.id !in sent } else emptyList()

/** Sends Acknowledge for one alert to the phone, the message's only content its opaque id. */
object WatchAcks {
    private const val TIMEOUT_SECONDS = 10L

    /**
     * Blocking (call it off the main thread): true when a connected phone took the message. The
     * phone checks the subscription and that the alert still repeats before acting on it.
     */
    fun send(context: Context, alert: WearAlert): Boolean = runCatching {
        val nodes = Tasks.await(Wearable.getNodeClient(context).connectedNodes, TIMEOUT_SECONDS, TimeUnit.SECONDS)
        val messages = Wearable.getMessageClient(context)
        nodes.count { node ->
            runCatching {
                Tasks.await(messages.sendMessage(node.id, WEAR_ACK_PATH, alert.id.encodeToByteArray()), TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }.isSuccess
        } > 0
    }.getOrDefault(false)
}
