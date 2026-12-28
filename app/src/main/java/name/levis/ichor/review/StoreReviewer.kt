package name.levis.ichor.review

import android.app.Activity
import android.content.Context

/**
 * Reviews on the store the app came from: Google Play's in-app review card in the Play build,
 * nothing in the open-source builds (see `createStoreReviewer`).
 */
interface StoreReviewer {
    /** Whether the build has a store to review the app on (the About link shows then). */
    val available: Boolean

    /**
     * Asks the store for its review card over [activity]. The store decides whether it shows
     * (it has its own quota) and never says whether the user rated: nothing to wait for.
     */
    fun request(activity: Activity)

    /** Opens the app's store listing, where the user can always rate it. */
    fun openListing(context: Context)
}
