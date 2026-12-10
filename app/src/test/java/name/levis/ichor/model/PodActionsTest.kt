package name.levis.ichor.model

import java.io.File
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import name.levis.ichor.data.TalosJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodActionsTest {
    private val fixture: File = listOf("../go/ichorgo/testdata/contract", "go/ichorgo/testdata/contract")
        .map { File(it, "pod-actions.json") }.first { it.isFile }

    @Test
    fun everyIdOfTheFixtureIsKnown() {
        val ids = TalosJson.parseToJsonElement(fixture.readText()).jsonObject.getValue("actions").jsonArray
            .map { it.jsonObject.getValue("id").jsonPrimitive.content }
        assertTrue(ids.isNotEmpty())
        ids.forEach { assertNotNull("unknown id $it", PodActionId.fromWire(it)) }
    }

    @Test
    fun idsFollowTheCoreCatalogue() {
        assertEquals(
            listOf(
                "logs", "previousLogs", "events", "explain", "logSearch", "liveFlows",
                "shell", "portForward", "yaml", "openOwner", "openNode",
                "pin", "share", "copyName", "addToHome", "delete",
            ),
            PodActionId.entries.map { it.wire },
        )
    }

    @Test
    fun anIdFromANewerCoreIsDropped() {
        val list = TalosJson.decodeFromString(
            PodActionList.serializer(),
            """{"namespace":"web","name":"api-1","found":true,"actions":[
              {"id":"logs","group":"observe","enabled":true},
              {"id":"evict","group":"act","enabled":true},
              {"id":"delete","group":"danger","enabled":false,"destructive":true,
               "denied":{"allowed":false,"verb":"delete","resource":"pods","namespace":"web","reason":"RBAC: no rule"}}
            ]}""",
        )
        assertEquals(listOf(PodActionId.LOGS, PodActionId.DELETE), list.actions.map { it.action })
        val delete = list.action(PodActionId.DELETE)!!
        assertFalse(delete.enabled)
        assertTrue(delete.destructive)
        assertEquals("pods", delete.denied?.resource)
        assertTrue(delete.denied!!.denied)
        assertNull(list.action(PodActionId.SHELL))
    }

    @Test
    fun aGonePodHasNoPod() {
        val list = TalosJson.decodeFromString(
            PodActionList.serializer(),
            """{"namespace":"web","name":"api-1","found":false,"actions":[{"id":"events","group":"observe","enabled":true}]}""",
        )
        assertFalse(list.found)
        assertNull(list.pod)
        assertEquals(listOf(PodActionId.EVENTS), list.actions.map { it.action })
    }

    @Test
    fun theClientIsWrittenInFull() {
        assertEquals(
            """{"platform":"android","ai":false,"logsBackend":false}""",
            TalosJson.encodeToString(PodActionsClient.serializer(), PodActionsClient.ANDROID),
        )
    }
}
