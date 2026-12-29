package name.levis.ichor.model

import name.levis.ichor.data.TalosJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosUpdateTest {

    private fun node(name: String, version: String, reachable: Boolean = true) =
        NodeOverview(node = "192.0.2.$name", hostname = name, reachable = reachable, version = version)

    @Test
    fun decodes() {
        val c = TalosJson.decodeFromString(
            TalosUpdateCheck.serializer(),
            """{"latest":"v1.14.2","latestDate":"2026-09-30T10:00:00Z","newer":true,"outdated":2,"oldest":"v1.13.5","notes":"https://github.com/siderolabs/talos/releases/tag/v1.14.2"}""",
        )
        assertTrue(c.newer)
        assertEquals(2, c.outdated)
    }

    @Test
    fun versionsCsv() {
        val nodes = listOf(node("1", "v1.14.1"), node("2", "v1.13.5"), node("3", "v1.14.1"), node("4", "v1.12.0", reachable = false), node("5", ""))
        assertEquals("v1.13.5,v1.14.1", nodeVersionsCsv(nodes))
    }

    @Test
    fun olderVersions() {
        assertTrue(isOlderVersion("v1.13.9", "v1.14.0"))
        assertTrue(isOlderVersion("v1.14.1", "v1.14.10"))
        assertTrue(isOlderVersion("v1.14.2-beta.1", "v1.14.2"))
        assertFalse(isOlderVersion("v1.14.2", "v1.14.2"))
        assertFalse(isOlderVersion("v1.15.0", "v1.14.2"))
        assertFalse(isOlderVersion("garbage", "v1.14.2"))
    }

    @Test
    fun heimdallReleasesOrderByTheirNumber() {
        assertTrue(isOlderVersion("v1.15.0-heimdall.9", "v1.15.0-heimdall.10"))
        assertTrue(isOlderVersion("v1.15.0-heimdall.3", "v1.15.0-heimdall.4"))
        assertFalse(isOlderVersion("v1.15.0-heimdall.10", "v1.15.0-heimdall.9"))
        assertFalse(isOlderVersion("v1.15.0-heimdall.2", "v1.15.0-heimdall.2"))
        assertTrue(isOlderVersion("v1.15.0-beta.1", "v1.15.0-beta.2"))
        assertTrue(isOlderVersion("v1.15.0-beta.9", "v1.15.0-rc.0"))
        assertFalse(isOlderVersion("v1.15.0", "v1.15.0-heimdall.1"))
    }

    @Test
    fun decodesTheOs() {
        val c = TalosJson.decodeFromString(
            TalosUpdateCheck.serializer(),
            """{"latest":"v1.15.0-heimdall.3","newer":true,"outdated":1,"os":"HeimdallOS","notes":"https://github.com/HeimdallOS/heimdall/releases/tag/v1.15.0-heimdall.3"}""",
        )
        assertEquals("HeimdallOS", c.os)
        assertEquals("Talos", TalosJson.decodeFromString(TalosUpdateCheck.serializer(), """{"latest":"v1.14.2"}""").os)
        val nodes = listOf(node("a", "v1.15.0-heimdall.2"), node("b", "v1.15.0-heimdall.3"))
        assertEquals(TalosUpdateOffer(c.latest, c.notes, outdated = 1, os = "HeimdallOS"), talosUpdateOffer(c, nodes, skipped = null))
    }

    @Test
    fun osName() {
        assertEquals("HeimdallOS", osNameOf("v1.15.0-heimdall.2"))
        assertEquals("Talos", osNameOf("v1.15.0"))
        assertEquals("Talos", osNameOf("v1.15.0-alpha.1"))
    }

    @Test
    fun clusterUpgradeListsTheReleasesOfTheNodesOs() {
        assertEquals("v1.15.0-heimdall.3", releaseListVersion("v1.15.0-heimdall.3", "v1.14.1"))
        assertEquals("v1.15.0-heimdall.2", releaseListVersion("", "v1.15.0-heimdall.10,v1.15.0-heimdall.2"))
        assertEquals("v1.13.5", releaseListVersion("", "v1.14.1,v1.13.5"))
        assertEquals("", releaseListVersion("", ""))
    }

    @Test
    fun outdatedOldestFirst() {
        val nodes = listOf(node("b", "v1.14.1"), node("a", "v1.13.5"), node("c", "v1.14.2"), node("d", "v1.13.0", reachable = false), node("e", "v1.14.1"))
        assertEquals(listOf("a", "b", "e"), outdatedNodes(nodes, "v1.14.2").map { it.hostname })
    }

    @Test
    fun offersTheReleaseWithTheNodesBehindIt() {
        val check = TalosUpdateCheck(latest = "v1.14.2", newer = true, notes = "https://example.org/v1.14.2")
        val nodes = listOf(node("b", "v1.14.1"), node("a", "v1.13.5"), node("c", "v1.14.2"))
        assertEquals(TalosUpdateOffer("v1.14.2", "https://example.org/v1.14.2", outdated = 2), talosUpdateOffer(check, nodes, skipped = null))
        // An answer for other versions (mid-upgrade, another cluster): the nodes are counted here.
        assertEquals(2, talosUpdateOffer(check.copy(newer = false), nodes, skipped = null)?.outdated)
        assertNull(talosUpdateOffer(check.copy(latest = ""), nodes, skipped = null))
        // Nobody reachable is behind.
        assertNull(talosUpdateOffer(check, listOf(node("c", "v1.14.2"), node("d", "v1.13.0", reachable = false)), skipped = null))
    }

    @Test
    fun aSkippedReleaseIsNotOfferedUntilTheNextOne() {
        val check = TalosUpdateCheck(latest = "v1.14.2", newer = true)
        val nodes = listOf(node("a", "v1.13.5"))
        assertNull(talosUpdateOffer(check, nodes, skipped = "v1.14.2"))
        assertNotNull(talosUpdateOffer(check.copy(latest = "v1.14.3"), nodes, skipped = "v1.14.2"))
        assertNotNull(talosUpdateOffer(check, nodes, skipped = ""))
    }

    @Test
    fun freshness() {
        assertTrue(talosUpdateFresh(1_000, "v1", "v1", 1_000 + TALOS_UPDATE_INTERVAL_MILLIS - 1))
        assertFalse(talosUpdateFresh(1_000, "v1", "v1", 1_000 + TALOS_UPDATE_INTERVAL_MILLIS))
        assertFalse(talosUpdateFresh(1_000, "v1", "v2", 1_001))
        assertFalse(talosUpdateFresh(0, null, "v1", 1))
    }
}
