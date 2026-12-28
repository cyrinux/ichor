package name.levis.ichor.review

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.core.content.edit
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import name.levis.ichor.TalosApp
import name.levis.ichor.model.isDemo
import name.levis.ichor.data.activeSummary

/** Lets the result of a run show before the store's card covers it. */
private const val ASK_DELAY_MS = 1_500L

/**
 * When to ask for a store review ([ReviewState.shouldAsk]): after a run succeeded, for someone
 * who uses the app, rarely. The store's card needs an activity in front, so a run that ended
 * in the background is asked about on the next resume. [enabled]: false in screenshot or demo
 * use, where nobody should be asked. [now]: the clock, for tests.
 */
class ReviewPrompter(
    private val prefs: SharedPreferences,
    /** Google Play's review card and listing in the Play build; nothing in the open-source ones. */
    val reviewer: StoreReviewer,
    private val enabled: () -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val main = Handler(Looper.getMainLooper())

    /** The activity in front, to show the card over; null while none is resumed. */
    private var resumed: Activity? = null

    /** From the activity's onCreate: counts the day and asks on resume when a good moment waits. */
    fun attach(activity: ComponentActivity) {
        if (!reviewer.available) return
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                resumed = activity
                save(load().opened(now()))
                maybeAsk()
            }

            override fun onPause(owner: LifecycleOwner) {
                if (resumed === activity) resumed = null
            }
        })
    }

    /** A run succeeded: ask now if the app is in front, else on its next resume. */
    fun succeeded() {
        if (!reviewer.available) return
        main.post {
            save(load().succeeded())
            maybeAsk()
        }
    }

    private fun maybeAsk() {
        if (!enabled() || !load().shouldAsk(now())) return
        main.postDelayed({
            val activity = resumed ?: return@postDelayed
            val state = load()
            if (!enabled() || !state.shouldAsk(now())) return@postDelayed
            save(state.asked(now()))
            reviewer.request(activity)
        }, ASK_DELAY_MS)
    }

    private fun load() = ReviewState(
        firstSeenAt = prefs.getLong(KEY_FIRST_SEEN, 0),
        activeDays = prefs.getInt(KEY_ACTIVE_DAYS, 0),
        lastActiveDay = prefs.getLong(KEY_LAST_ACTIVE_DAY, -1),
        lastAskedAt = prefs.getLong(KEY_LAST_ASKED, 0),
        asks = prefs.getInt(KEY_ASKS, 0),
        goodMoment = prefs.getBoolean(KEY_GOOD_MOMENT, false),
    )

    private fun save(state: ReviewState) = prefs.edit {
        putLong(KEY_FIRST_SEEN, state.firstSeenAt)
        putInt(KEY_ACTIVE_DAYS, state.activeDays)
        putLong(KEY_LAST_ACTIVE_DAY, state.lastActiveDay)
        putLong(KEY_LAST_ASKED, state.lastAskedAt)
        putInt(KEY_ASKS, state.asks)
        putBoolean(KEY_GOOD_MOMENT, state.goodMoment)
    }

    companion object {
        const val PREFS = "ichor-review"
        private const val KEY_FIRST_SEEN = "first_seen_at"
        private const val KEY_ACTIVE_DAYS = "active_days"
        private const val KEY_LAST_ACTIVE_DAY = "last_active_day"
        private const val KEY_LAST_ASKED = "last_asked_at"
        private const val KEY_ASKS = "asks"
        private const val KEY_GOOD_MOMENT = "good_moment"
    }
}

/** The app's prompter: nobody is asked in screenshot mode or on the demo cluster. */
fun newReviewPrompter(app: TalosApp) = ReviewPrompter(
    app.getSharedPreferences(ReviewPrompter.PREFS, Context.MODE_PRIVATE),
    createStoreReviewer(app),
    enabled = { !app.uiPreferences.privacyMask.value.enabled && app.configRepository.config.value?.activeSummary?.isDemo != true },
)
