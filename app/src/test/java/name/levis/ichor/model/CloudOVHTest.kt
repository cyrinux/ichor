package name.levis.ichor.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import name.levis.ichor.data.JoinRequest
import name.levis.ichor.data.TalosJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudOVHTest {
    private val options = TalosJson.decodeFromString(
        OVHOptions.serializer(),
        """
        {"project":"scratch","currency":"EUR","regions":["DE1","GRA11"],
         "flavors":[{"id":"a","name":"b3-8","region":"GRA11","vcpus":2,"ramGB":8,"diskGB":50,"hourly":"0.0512"},
                    {"id":"b","name":"b3-8","region":"DE1","vcpus":2,"ramGB":8,"diskGB":50,"hourly":""}],
         "images":[{"id":"t","name":"Talos","region":"GRA11","private":true,"talos":true},
                   {"id":"d","name":"Debian","region":"DE1","private":false,"talos":false}]}
        """,
    )

    @Test
    fun aRegionListsOnlyItsOwn() {
        assertEquals(listOf("a"), options.flavorsIn("GRA11").map { it.id })
        assertEquals(listOf("t"), options.imagesIn("GRA11").map { it.id })
        assertFalse(options.imagesIn("DE1").any { it.talos })
        assertTrue(options.flavorsIn("elsewhere").isEmpty())
    }

    @Test
    fun aFlavorWithoutACatalogHasNoPrice() {
        assertEquals("0.0512", options.flavorsIn("GRA11").single().hourly)
        assertEquals("", options.flavorsIn("DE1").single().hourly)
    }

    @Test
    fun theCheckTellsAnUncheckedRightApart() {
        val check = TalosJson.decodeFromString(OVHCheck.serializer(), """{"project":"scratch","projects":["scratch"],"canCreate":false,"checked":false}""")
        assertFalse(check.checked)
        assertEquals(listOf("scratch"), check.projects)
    }

    @Test
    fun theImageRowGoesFirstWhereNoTalosImageIsListed() {
        assertTrue(options.needsTalosImage("DE1"))
        assertFalse(options.needsTalosImage("GRA11"))
        assertTrue(options.needsTalosImage("elsewhere"))
    }

    @Test
    fun theImageSpecUsesTheCoresNames() {
        val everyKey = Json(TalosJson) { encodeDefaults = true }
        val encoded = everyKey.encodeToJsonElement(OVHImageSpec.serializer(), OVHImageSpec(templateNode = "10.0.0.2", region = "GRA11")).jsonObject
        assertEquals(setOf("templateNode", "region", "flavorId", "name"), encoded.keys)
        assertEquals("GRA11", encoded["region"]?.jsonPrimitive?.content)
        assertEquals("", encoded["flavorId"]?.jsonPrimitive?.content)
    }

    @Test
    fun theImageCostAndResultDecode() {
        val cost = TalosJson.decodeFromString(OVHImageCost.serializer(), """{"flavor":"d2-2","hourly":"0.0099","currency":"EUR","region":"GRA11"}""")
        assertEquals("0.0099 EUR", cost.hourlyPrice)
        assertEquals(null, cost.copy(hourly = "").hourlyPrice)
        assertEquals("0.0099", cost.copy(currency = "").hourlyPrice)
        val result = TalosJson.decodeFromString(
            OVHImageResult.serializer(),
            """{"imageId":"snap-1","name":"talos-v1.12.0-0123456789ab","region":"GRA11","sizeGB":2.5,"created":"2026-01-02T03:04:05Z"}""",
        )
        assertEquals("snap-1", result.imageId)
        assertEquals("talos-v1.12.0-0123456789ab", result.name)
        assertEquals(2.5, result.sizeGB, 0.0)
    }

    @Test
    fun anImageRunHasTheRescueSteps() {
        val request = JoinRequest(address = "", template = "", role = "", hostname = "Talos GRA11", disk = "", staticAddress = "", ovhImage = OVHImageSpec(region = "GRA11"))
        assertEquals(ImageRunKind.OVH_IMAGE, request.imageKind)
        assertEquals(listOf(JoinPhase.CREATING, JoinPhase.RESCUE, JoinPhase.WRITING, JoinPhase.SNAPSHOT, JoinPhase.CLEANUP, JoinPhase.DONE), request.phases)
        assertTrue(request.imageRun)
        assertFalse(request.cloud)
    }
}
