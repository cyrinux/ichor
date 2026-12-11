package name.levis.ichor.wear

import name.levis.ichor.model.NodeHealth
import name.levis.ichor.model.NodeHealth.NOT_READY
import name.levis.ichor.model.NodeHealth.READY
import name.levis.ichor.model.NodeHealth.UNREACHABLE
import name.levis.ichor.monitor.Alert
import name.levis.ichor.monitor.AlertKind
import name.levis.ichor.monitor.ClusterSnapshot
import name.levis.ichor.monitor.MonitorState
import name.levis.ichor.monitor.NodeState
import name.levis.ichor.widget.WearAlert
import name.levis.ichor.widget.WearPayload
import name.levis.ichor.widget.decodeWearPayload
import name.levis.ichor.widget.encodeWearPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearAlertsTest {

    private val now = 1_800_000_000_000L

    private fun snap(context: String, fingerprint: String, vararg nodes: Pair<String, NodeHealth>, repeating: List<String> = emptyList()) =
        ClusterSnapshot(
            context = context,
            takenAt = now,
            nodes = nodes.associate { (addr, h) -> addr to NodeState("host-$addr.lab.example", h) },
            fingerprint = fingerprint,
            repeating = repeating,
        )

    private val none = { _: String, _: String -> false }

    @Test
    fun onlyTheRepeatingAlertsStillFiringAndNotAcknowledgedGoToTheWatch() {
        val state = MonitorState(
            mapOf(
                "lab" to snap("lab", "fl", "a" to NOT_READY, "b" to UNREACHABLE, "c" to READY, repeating = listOf("node:a", "node:b", "node:c")),
                "edge" to snap("edge", "fe", "d" to NOT_READY),
            ),
        )
        val acked = { cluster: String, key: String -> cluster == "fl" && key == "node:b" }
        val alerts = repeatingAlertsOf(state, acked, { it.context })
        // node:c is ready again (not firing), node:b acknowledged, edge's alert does not repeat.
        assertEquals(listOf("fl" to "node:a"), alerts.map { it.fingerprint to it.alert.key })
    }

    @Test
    fun theClustersComeInLabelOrderAndAtMostFive() {
        val nodes = (1..4).map { "n$it" to NOT_READY }.toTypedArray()
        val keys = (1..4).map { "node:n$it" }
        val state = MonitorState(
            mapOf(
                "zeta" to snap("zeta", "fz", *nodes, repeating = keys),
                "alpha" to snap("alpha", "fa", *nodes, repeating = keys),
            ),
        )
        val alerts = repeatingAlertsOf(state, none, { it.context })
        assertEquals(5, alerts.size)
        assertEquals(listOf("fa", "fa", "fa", "fa", "fz"), alerts.map { it.fingerprint })
    }

    @Test
    fun aClusterWithoutFingerprintIsLeftOut() {
        val state = MonitorState(mapOf("x" to snap("x", "", "a" to NOT_READY, repeating = listOf("node:a"))))
        assertTrue(repeatingAlertsOf(state, none, { it.context }).isEmpty())
    }

    @Test
    fun theWatchGetsAnOpaqueStableIdNeverTheKey() {
        val id = wearAlertId("fl", "node:192.0.2.11")
        assertEquals(id, wearAlertId("fl", "node:192.0.2.11"))
        assertEquals(24, id.length)
        assertFalse(id.contains("192"))
        assertNotEquals(id, wearAlertId("fe", "node:192.0.2.11"))
        assertNotEquals(id, wearAlertId("fl", "node:192.0.2.12"))
    }

    @Test
    fun aTitleNamesNoFullHostNameNorAddress() {
        val node = Alert("node:a", AlertKind.NODE_NOT_READY, true, subject = "cp-1.lab.example")
        assertEquals("cp-1", watchTitleAlert(node, plain = false)?.subject)
        assertNull(watchTitleAlert(node.copy(subject = "192.0.2.11"), plain = false))
        assertNull(watchTitleAlert(node, plain = true))
        val etcd = Alert("etcd:m1:NOSPACE", AlertKind.ETCD_ALARM, true, subject = "NOSPACE", detail = "m1")
        assertEquals(etcd, watchTitleAlert(etcd, plain = false))
        // Other kinds can name a host or carry a plugin's own text: the plain title.
        assertNull(watchTitleAlert(Alert("sensor:x", AlertKind.SENSOR_PROBLEM, true, subject = "x", detail = "worker-1.lab.example"), plain = false))
        assertNull(watchTitleAlert(Alert("plugin:x", AlertKind.PLUGIN_PROBLEM, true, subject = "anything"), plain = false))
    }

    @Test
    fun aPayloadFromAnOlderPhoneHasNoPlusAndNoAlerts() {
        val old = """{"clusters":[],"fleet":null}"""
        val decoded = decodeWearPayload(old.encodeToByteArray())!!
        assertFalse(decoded.plus)
        assertTrue(decoded.repeating.isEmpty())
    }

    @Test
    fun theAlertsTravelToTheWatch() {
        val payload = WearPayload(plus = true, repeating = listOf(WearAlert("abc", "lab", "Node cp-1 is not ready")))
        assertEquals(payload, decodeWearPayload(encodeWearPayload(payload)))
    }
}
