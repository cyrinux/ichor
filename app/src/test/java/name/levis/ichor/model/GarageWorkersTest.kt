package name.levis.ichor.model

import name.levis.ichor.data.TalosJson
import name.levis.ichor.ui.dataservices.sampled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GarageWorkersTest {
    // Shaped like KubeGarageWorkers' answer (the demo node), with a field the app does not know.
    private val json = """
        {"id":"1b7e44c9a2f03d58","error":"","futureField":1,"workers":[
          {"id":47,"name":"block_ref sync","table":"block_ref","kind":"sync","state":"busy","errors":240,"consecutiveErrors":239,
           "lastError":"Network error","lastErrorSecs":34,"tranquility":-1,"queue":1,"persistentErrors":-1,"progress":"","freeform":[]},
          {"id":26,"name":"object Merkle","table":"object","kind":"merkle","state":"busy","queue":281},
          {"id":9,"name":"Block scrub worker","kind":"scrub","state":"idle","tranquility":4,"queue":-1},
          {"id":10,"name":"admin_token Merkle","table":"admin_token","kind":"merkle","state":"idle","queue":0}]}
    """.trimIndent()

    private val node = TalosJson.decodeFromString(GarageWorkerNode.serializer(), json)

    @Test
    fun decodesTheWorkers() {
        assertEquals(listOf(47L, 26L, 9L, 10L), node.workers.map { it.id })
        assertTrue(node.workers[0].failing)
        assertEquals("Network error", node.workers[0].lastError)
        assertTrue(node.workers[1].active)
        assertFalse("a busy worker always shows", node.workers[1].quiet)
        assertEquals(-1L, node.workers[1].lastErrorSecs)
        assertTrue("an idle worker with only a tranquility folds away", node.workers[2].quiet)
        assertTrue(node.workers[3].quiet)
    }

    @Test
    fun samplingKeepsTheLastReadsAndDropsGoneWorkers() {
        var queues: Map<Long, List<Pair<Long, Long>>> = mapOf(99L to listOf(0L to 5L))
        repeat(45) { i -> queues = sampled(queues, node, i * 15_000L) }
        assertNull(queues[99L])
        assertNull("no queue, no samples", queues[9L])
        assertEquals(40, queues[26L]?.size)
        assertEquals(0.0, queueRatePerMinute(queues[26L].orEmpty())!!, 0.0)
    }

    @Test
    fun ratePerMinute() {
        assertNull(queueRatePerMinute(emptyList()))
        assertNull(queueRatePerMinute(listOf(0L to 10L)))
        assertEquals(-300.0, queueRatePerMinute(listOf(0L to 1000L, 120_000L to 400L))!!, 0.001)
    }
}
