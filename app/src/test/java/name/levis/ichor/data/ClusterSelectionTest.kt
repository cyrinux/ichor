package name.levis.ichor.data

import name.levis.ichor.model.ConfigSummary
import name.levis.ichor.model.ContextSummary
import name.levis.ichor.model.KIND_KUBE
import name.levis.ichor.ui.backup.BackupClusterChoice
import name.levis.ichor.ui.backup.backupSelectionOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ClusterSelectionTest {
    private val stored = StoredConfig(
        talosYaml = "talos",
        kubeYaml = "kube",
        summary = ConfigSummary(
            current = "prod",
            contexts = listOf(
                ContextSummary("prod", fingerprint = "fp-prod"),
                ContextSummary("lab", fingerprint = "fp-lab"),
                ContextSummary("eks", fingerprint = "fp-eks", kind = KIND_KUBE),
            ),
        ),
        activeContext = "lab",
    )

    private fun select(clusters: Set<String>?) = backupSelection(
        stored,
        clusters,
        keepTalos = { yaml, names -> "$yaml$names" },
        keepKube = { yaml, names -> "$yaml$names" },
    )

    @Test
    fun everyClusterKeepsTheStoredConfig() {
        assertSame(stored, select(null))
        assertSame(stored, select(setOf("prod", "lab", "eks")))
    }

    @Test
    fun someClustersKeepTheirContextsAndOptionsOnly() {
        val kept = select(setOf("lab", "eks"))
        assertEquals("talos[\"lab\",\"eks\"]", kept.talosYaml)
        assertEquals("kube[\"lab\",\"eks\"]", kept.kubeYaml)
        assertEquals(listOf("fp-lab", "fp-eks"), kept.summary.contexts.map { it.fingerprint })
        assertEquals(0, kept.summary.contexts.indexOfFirst { it.name == kept.activeContext })
    }

    @Test
    fun noKubeconfigStoredStaysEmpty() {
        val kept = backupSelection(stored.copy(kubeYaml = ""), setOf("prod"), { y, _ -> y }, { _, _ -> error("not called") })
        assertEquals("", kept.kubeYaml)
    }

    @Test(expected = NoConfigException::class)
    fun noClusterSelectedIsRefused() {
        select(setOf("gone"))
    }

    @Test
    fun shareCodesExportTheContextFromItsOwnConfig() {
        val talos = clusterShareCodes(stored, "lab", { y, c -> "$y:$c" }, { _, _ -> error("kube") }) { """["$it"]""" }
        assertEquals(listOf("talos:lab"), talos)
        val kube = clusterShareCodes(stored, "eks", { _, _ -> error("talos") }, { y, c -> "$y:$c" }) { """["a","$it"]""" }
        assertEquals(listOf("a", "kube:eks"), kube)
    }

    @Test(expected = NoConfigException::class)
    fun sharingAnUnknownClusterIsRefused() {
        clusterShareCodes(stored, "gone", { _, _ -> "" }, { _, _ -> "" }) { "[]" }
    }

    @Test
    fun allTickedIsAFullBackup() {
        val choices = listOf(BackupClusterChoice("prod", "Prod"), BackupClusterChoice("lab", "Lab"))
        assertNull(backupSelectionOf(choices, setOf("prod", "lab")))
        assertEquals(setOf("lab"), backupSelectionOf(choices, setOf("lab")))
    }
}
