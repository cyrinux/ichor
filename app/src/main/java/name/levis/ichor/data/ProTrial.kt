package name.levis.ichor.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How long the Pro trial of the Play build lasts: a week from the first real cluster. */
const val PRO_TRIAL_MS: Long = 7L * 24 * 60 * 60 * 1000

/** Where the Pro trial is at: never started, running until [Active.endsAt], or over. */
sealed interface ProTrialState {
    data object None : ProTrialState

    data class Active(val endsAt: Long) : ProTrialState

    data object Ended : ProTrialState
}

/**
 * The trial's state for a start at [startedAt] (null: never started) and the latest time the app
 * has seen, [seenAt]. Using the latest time seen, not the clock alone, keeps a clock set back from
 * reopening the trial.
 */
fun proTrialState(startedAt: Long?, seenAt: Long): ProTrialState = when {
    startedAt == null -> ProTrialState.None
    seenAt >= startedAt + PRO_TRIAL_MS -> ProTrialState.Ended
    else -> ProTrialState.Active(startedAt + PRO_TRIAL_MS)
}

/**
 * Whole days left of a trial ending at [endsAt], seen at [now]: a part day counts as a day, so the
 * last day reads 1, never 0.
 */
fun proTrialDaysLeft(endsAt: Long, now: Long): Int {
    val left = (endsAt - now).coerceAtLeast(0)
    return ((left + DAY_MS - 1) / DAY_MS).toInt().coerceAtLeast(1)
}

private const val DAY_MS: Long = 24 * 60 * 60 * 1000

/**
 * The Play build's one-week Pro trial, started once, at the first real cluster of a new install
 * (see [proOnboardingStep]). Kept in [FILE], which the Play build backs up with ichor-legacy.xml,
 * so reinstalling or a new phone restored from a backup does not start it again. Also remembers
 * whether the "trial over" page was shown. Never created without the paywall.
 */
class ProTrial(private val prefs: SharedPreferences, private val clock: () -> Long = System::currentTimeMillis) {
    private val _state = MutableStateFlow(compute())
    val state: StateFlow<ProTrialState> = _state.asStateFlow()

    private val _endNoticeSeen = MutableStateFlow(prefs.getBoolean(KEY_END_SEEN, false))

    /** Whether the "trial over" page was dismissed. */
    val endNoticeSeen: StateFlow<Boolean> = _endNoticeSeen.asStateFlow()

    /** Starts the trial now, once: a later call, even after it ended, does nothing. */
    fun start() {
        if (prefs.contains(KEY_STARTED)) return
        val now = clock()
        prefs.edit().putLong(KEY_STARTED, now).putLong(KEY_SEEN, now).apply()
        _state.value = compute()
    }

    /** Re-reads the clock: the trial ends while the app runs, or between two opens. */
    fun refresh() {
        _state.value = compute()
    }

    /**
     * [refresh] only once the week is due to end: cheap enough for every access read, so that a
     * process kept alive by background work (no foreground, a delay paused in deep sleep) still
     * ends the trial on time.
     */
    fun refreshIfDue() {
        val state = _state.value
        if (state is ProTrialState.Active && clock() >= state.endsAt) refresh()
    }

    fun endNoticeSeen() {
        prefs.edit().putBoolean(KEY_END_SEEN, true).apply()
        _endNoticeSeen.value = true
    }

    /** Milliseconds until the trial ends; null when it is not running. */
    fun remainingMs(): Long? = (state.value as? ProTrialState.Active)?.let { (it.endsAt - clock()).coerceAtLeast(0) }

    private fun compute(): ProTrialState {
        val started = if (prefs.contains(KEY_STARTED)) prefs.getLong(KEY_STARTED, 0) else return ProTrialState.None
        val seen = maxOf(prefs.getLong(KEY_SEEN, started), clock())
        prefs.edit().putLong(KEY_SEEN, seen).apply()
        return proTrialState(started, seen)
    }

    companion object {
        /** Backed up in the Play build: see src/play/res/xml. */
        const val FILE = "ichor-pro-trial"
        private const val KEY_STARTED = "started"
        private const val KEY_SEEN = "seen"
        private const val KEY_END_SEEN = "end_seen"
    }
}
