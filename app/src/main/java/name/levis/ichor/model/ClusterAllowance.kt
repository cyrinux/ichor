package name.levis.ichor.model

import name.levis.ichor.data.Access

/**
 * How many clusters the user may use (the Play build's free tier, see [Access]): the first Talos
 * cluster (Omni included) and the first Kubernetes cluster are free, the next
 * [Access.extraClusters] clusters of either kind are allowed, the rest are locked. Locked
 * clusters stay stored: they are never deleted, only kept from use. The demo never counts, and
 * Pro locks nothing. Pure: every function reads the contexts in their stored order.
 */
enum class AllowanceBucket { TALOS, KUBE }

/** "[used] of [allowed] clusters used", on the Pro screen. */
data class AllowanceSlots(val used: Int, val allowed: Int)

/** One cluster: the indexes of its contexts in the stored order, and the bucket it counts in. */
private data class AllowanceGroup(val indexes: List<Int>, val bucket: AllowanceBucket)

/** A cluster key no stored context has: the cluster a new one would be. */
private const val NEW_CLUSTER_KEY = "\u0000new-cluster"

/** The names of the contexts of [contexts] that [access] locks. */
fun lockedContexts(contexts: List<ContextSummary>, access: Access): Set<String> =
    lockedIndexes(contexts, access).map { contexts[it].name }.toSet()

/** The indexes of [adding] that would be locked once added after [existing]. */
fun lockedAdditions(existing: List<ContextSummary>, adding: List<ContextSummary>, access: Access): Set<Int> =
    lockedIndexes(existing + adding, access).filter { it >= existing.size }.map { it - existing.size }.toSet()

/** Whether adding [adding] after [existing] would bring a locked cluster. */
fun wouldExceed(existing: List<ContextSummary>, adding: List<ContextSummary>, access: Access): Boolean =
    lockedAdditions(existing, adding, access).isNotEmpty()

/** Whether a new cluster of [kind] ([KIND_TALOS] or [KIND_KUBE]) would be usable after [existing]. */
fun hasRoomFor(existing: List<ContextSummary>, kind: String, access: Access): Boolean =
    !wouldExceed(existing, listOf(ContextSummary(name = "", clusterId = NEW_CLUSTER_KEY, kind = kind)), access)

/**
 * Of the [wanted] indexes of [adding] (an import preview's checked rows), those kept: in order,
 * each one that is not locked by the ones kept before it.
 */
fun fittingChoices(existing: List<ContextSummary>, adding: List<ContextSummary>, wanted: Set<Int>, access: Access): Set<Int> =
    wanted.sorted().fold(emptySet()) { kept, index ->
        if (lockedIfAdded(existing, adding, kept, index, access)) kept else kept + index
    }

/** The unchecked rows of [adding] that could not be checked next to [included]: shown disabled, with an Unlock. */
fun lockedChoices(existing: List<ContextSummary>, adding: List<ContextSummary>, included: Set<Int>, access: Access): Set<Int> =
    adding.indices.filter { it !in included && lockedIfAdded(existing, adding, included, it, access) }.toSet()

/** The clusters [contexts] holds (the demo apart) and how many [access] allows. */
fun allowanceSlots(contexts: List<ContextSummary>, access: Access): AllowanceSlots {
    val allowed = AllowanceBucket.entries.size.toLong() + access.extraClusters
    return AllowanceSlots(used = allowanceGroups(contexts).size, allowed = allowed.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
}

private fun lockedIfAdded(existing: List<ContextSummary>, adding: List<ContextSummary>, kept: Set<Int>, index: Int, access: Access): Boolean {
    val order = (kept + index).sorted()
    val locked = lockedAdditions(existing, order.map { adding[it] }, access)
    return order.indexOf(index) in locked
}

private fun lockedIndexes(contexts: List<ContextSummary>, access: Access): Set<Int> {
    if (access.pro) return emptySet()
    val groups = allowanceGroups(contexts)
    val free = AllowanceBucket.entries.mapNotNull { bucket -> groups.firstOrNull { it.bucket == bucket } }.toSet()
    val locked = groups.filter { it !in free }.drop(access.extraClusters.coerceAtLeast(0))
    return locked.flatMap { it.indexes }.toSet()
}

/**
 * The clusters of [contexts], in the order of their first context: the contexts of one cluster
 * share a cluster id, and a kubeconfig cluster a Talos cluster reaches Kubernetes through
 * ([ContextSummary.kubeAccess]) is part of that Talos cluster. Demo contexts are left out.
 */
private fun allowanceGroups(contexts: List<ContextSummary>): List<AllowanceGroup> {
    val alias = contexts.filter { !it.isKube && it.kubeAccess.isNotEmpty() }
        .mapNotNull { talos -> contexts.firstOrNull { it.isKube && it.fingerprint == talos.kubeAccess }?.let { ownKey(it) to ownKey(talos) } }
        .toMap()
    return contexts.indices
        .filterNot { contexts[it].isDemo }
        .groupBy { ownKey(contexts[it]).let { key -> alias[key] ?: key } }
        .values
        .map { indexes ->
            val bucket = if (indexes.any { !contexts[it].isKube }) AllowanceBucket.TALOS else AllowanceBucket.KUBE
            AllowanceGroup(indexes, bucket)
        }
}

/** Which cluster [context] is of: its cluster id, else the context on its own. */
private fun ownKey(context: ContextSummary): String = context.clusterId.ifBlank { context.fingerprint.ifBlank { context.name } }
