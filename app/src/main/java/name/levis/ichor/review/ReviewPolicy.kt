package name.levis.ichor.review

import java.util.concurrent.TimeUnit

/** Days since the first launch this version of the app saw before the first ask. */
internal const val REVIEW_MIN_INSTALL_DAYS = 5

/** Different days the app was opened before the first ask. */
internal const val REVIEW_MIN_ACTIVE_DAYS = 3

/** Days between two asks. Play limits how often its card shows anyway; this keeps the app quiet. */
internal const val REVIEW_REASK_DAYS = 120

/** Asks in the life of an install: after that the About link stays, the app never asks again. */
internal const val REVIEW_MAX_ASKS = 3

private val DAY_MS = TimeUnit.DAYS.toMillis(1)

/**
 * What the app remembers to decide when to ask for a store review. [goodMoment]: a run
 * (upgrade, maintenance, rollout…) just succeeded and the app has not asked since.
 */
data class ReviewState(
    val firstSeenAt: Long = 0,
    val activeDays: Int = 0,
    /** The day number (UTC days since the epoch) of the last counted active day. */
    val lastActiveDay: Long = -1,
    val lastAskedAt: Long = 0,
    val asks: Int = 0,
    val goodMoment: Boolean = false,
)

/** [this] with the app opened at [now]: the first launch noted, a new day counted once. */
fun ReviewState.opened(now: Long): ReviewState {
    val day = Math.floorDiv(now, DAY_MS)
    val seen = if (firstSeenAt == 0L) copy(firstSeenAt = now) else this
    return if (day == seen.lastActiveDay) seen else seen.copy(activeDays = seen.activeDays + 1, lastActiveDay = day)
}

/** [this] once a run succeeded. */
fun ReviewState.succeeded(): ReviewState = copy(goodMoment = true)

/** [this] once the store's review flow was asked for at [now]. */
fun ReviewState.asked(now: Long): ReviewState = copy(lastAskedAt = now, asks = asks + 1, goodMoment = false)

/**
 * Whether to ask now: right after something went well, for someone who has used the app on a
 * few days, never more than [REVIEW_MAX_ASKS] times nor twice within [REVIEW_REASK_DAYS].
 */
fun ReviewState.shouldAsk(now: Long): Boolean = when {
    !goodMoment -> false
    asks >= REVIEW_MAX_ASKS -> false
    firstSeenAt == 0L || now - firstSeenAt < REVIEW_MIN_INSTALL_DAYS * DAY_MS -> false
    activeDays < REVIEW_MIN_ACTIVE_DAYS -> false
    else -> lastAskedAt == 0L || now - lastAskedAt >= REVIEW_REASK_DAYS * DAY_MS
}
