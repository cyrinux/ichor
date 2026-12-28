package name.levis.ichor.data

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll

/**
 * [block] for each of [items], at most [limit] at a time, in the order of [items]; a failure is
 * left out (its slot is null) so one bad node never fails the whole read. [limit] defaults to
 * [NODE_QUERY_PARALLELISM]: a cluster's nodes are all asked for the same thing, and one phone
 * must not open a hundred streams at once.
 */
suspend fun <T, R : Any> List<T>.mapBounded(
    limit: Int = NODE_QUERY_PARALLELISM,
    block: suspend (T) -> R,
): List<R> = coroutineScope {
    val permits = Semaphore(limit)
    map { item -> async { permits.withPermit { runCatching { block(item) }.getOrNull() } } }
        .awaitAll()
        .filterNotNull()
}
