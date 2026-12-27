package name.levis.ichor.model

import name.levis.ichor.data.Access
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterAllowanceTest {
    private val free = Access(pro = false, extraClusters = 0)
    private val onePack = Access(pro = false, extraClusters = 3)
    private val pro = Access(pro = true, extraClusters = 0)

    private fun talos(name: String, cluster: String = name, kubeAccess: String = "", omni: Boolean = false, demo: Boolean = false) =
        ContextSummary(name = name, fingerprint = "fp-$name", clusterId = cluster, kind = KIND_TALOS, kubeAccess = kubeAccess, omni = omni, demo = demo)

    private fun kube(name: String, cluster: String = name, demo: Boolean = false) =
        ContextSummary(name = name, fingerprint = "fp-$name", clusterId = cluster, kind = KIND_KUBE, demo = demo)

    @Test
    fun oneTalosAndOneKubernetesClusterAreFree() {
        val contexts = listOf(talos("alpha"), kube("beta"))
        assertEquals(emptySet<String>(), lockedContexts(contexts, free))
    }

    @Test
    fun theSecondClusterOfABucketIsLockedInStoredOrder() {
        val contexts = listOf(talos("alpha"), kube("beta"), talos("gamma"), kube("delta"))
        assertEquals(setOf("gamma", "delta"), lockedContexts(contexts, free))
    }

    @Test
    fun aTalosClusterAndItsOwnKubeconfigCountAsOne() {
        val contexts = listOf(talos("alpha", kubeAccess = "fp-alpha-kube"), kube("alpha-kube"), kube("beta"))
        // alpha-kube belongs to alpha (Talos bucket): beta is still the free Kubernetes cluster.
        assertEquals(emptySet<String>(), lockedContexts(contexts, free))
    }

    @Test
    fun aLinkedKubeconfigFollowsItsTalosCluster() {
        val contexts = listOf(talos("alpha"), talos("beta", kubeAccess = "fp-beta-kube"), kube("beta-kube"))
        assertEquals(setOf("beta", "beta-kube"), lockedContexts(contexts, free))
    }

    @Test
    fun contextsOfTheSameClusterCountOnce() {
        val contexts = listOf(talos("alpha-admin", cluster = "alpha"), talos("alpha-reader", cluster = "alpha"), kube("beta"))
        assertEquals(emptySet<String>(), lockedContexts(contexts, free))
    }

    @Test
    fun omniIsTalos() {
        val contexts = listOf(talos("alpha", omni = true), talos("beta"), kube("gamma"))
        assertEquals(setOf("beta"), lockedContexts(contexts, free))
    }

    @Test
    fun theDemoNeverCounts() {
        val contexts = listOf(talos("demo", demo = true), kube("demo-kube", demo = true), talos("alpha"), kube("beta"))
        assertEquals(emptySet<String>(), lockedContexts(contexts, free))
    }

    @Test
    fun packsAllowTheNextClustersWhateverTheirKind() {
        val contexts = listOf(talos("alpha"), kube("beta")) + (1..4).map { talos("extra-$it") } + kube("last")
        assertEquals(setOf("extra-4", "last"), lockedContexts(contexts, onePack))
    }

    @Test
    fun proLocksNothing() {
        val contexts = (1..10).map { talos("t$it") } + (1..10).map { kube("k$it") }
        assertEquals(emptySet<String>(), lockedContexts(contexts, pro))
        assertEquals(emptySet<String>(), lockedContexts(contexts, Access.UNLIMITED))
    }

    @Test
    fun removingAClusterFreesItsSlot() {
        val contexts = listOf(talos("alpha"), talos("beta"))
        assertEquals(setOf("beta"), lockedContexts(contexts, free))
        assertEquals(emptySet<String>(), lockedContexts(contexts.drop(1), free))
    }

    @Test
    fun wouldExceedForAMultiContextImport() {
        val existing = listOf(talos("alpha"))
        assertFalse(wouldExceed(existing, listOf(kube("beta")), free))
        assertTrue(wouldExceed(existing, listOf(kube("beta"), kube("gamma")), free))
        assertEquals(setOf(1), lockedAdditions(existing, listOf(kube("beta"), kube("gamma")), free))
        assertFalse(wouldExceed(existing, listOf(kube("beta"), kube("gamma")), onePack))
        assertFalse(wouldExceed(existing, listOf(kube("beta"), kube("gamma")), pro))
    }

    @Test
    fun reimportingAStoredClusterAddsNothing() {
        val existing = listOf(talos("alpha"))
        assertFalse(wouldExceed(existing, listOf(talos("alpha-2", cluster = "alpha")), free))
    }

    @Test
    fun hasRoomForAKind() {
        assertTrue(hasRoomFor(emptyList(), KIND_TALOS, free))
        assertFalse(hasRoomFor(listOf(talos("alpha")), KIND_TALOS, free))
        assertTrue(hasRoomFor(listOf(talos("alpha")), KIND_KUBE, free))
        assertTrue(hasRoomFor(listOf(talos("alpha")), KIND_TALOS, onePack))
    }

    @Test
    fun choicesKeepTheFirstThatFitAndLockTheRest() {
        val existing = listOf(talos("alpha"))
        val adding = listOf(kube("beta"), kube("gamma"), kube("delta"))
        assertEquals(setOf(0), fittingChoices(existing, adding, wanted = setOf(0, 1, 2), access = free))
        // Unchecking beta frees its slot: the others may take it.
        assertEquals(setOf(1, 2), lockedChoices(existing, adding, included = setOf(0), access = free))
        assertEquals(emptySet<Int>(), lockedChoices(existing, adding, included = emptySet(), access = free))
        assertEquals(emptySet<Int>(), lockedChoices(existing, adding, included = setOf(0), access = pro))
    }

    @Test
    fun slotsCountTheClustersAndTheAllowance() {
        val contexts = listOf(talos("alpha", kubeAccess = "fp-alpha-kube"), kube("alpha-kube"), kube("beta"), talos("demo", demo = true))
        assertEquals(AllowanceSlots(used = 2, allowed = 2), allowanceSlots(contexts, free))
        assertEquals(AllowanceSlots(used = 2, allowed = 5), allowanceSlots(contexts, onePack))
    }
}
