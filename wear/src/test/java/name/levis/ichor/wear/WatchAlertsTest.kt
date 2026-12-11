package name.levis.ichor.wear

import name.levis.ichor.widget.WearAlert
import name.levis.ichor.widget.WearPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchAlertsTest {

    private val one = WearAlert("a1", "lab", "Node cp-1 is not ready")
    private val two = WearAlert("a2", "edge", "etcd alarm")

    @Test
    fun withoutPlusTheWatchOffersNothing() {
        assertTrue(watchAlerts(WearPayload(plus = false, repeating = listOf(one)), emptySet()).isEmpty())
        assertTrue(watchAlerts(null, emptySet()).isEmpty())
    }

    @Test
    fun anAlertAcknowledgedHereIsHiddenUntilThePhoneAnswers() {
        val payload = WearPayload(plus = true, repeating = listOf(one, two))
        assertEquals(listOf(one, two), watchAlerts(payload, emptySet()))
        assertEquals(listOf(two), watchAlerts(payload, setOf("a1")))
    }
}
