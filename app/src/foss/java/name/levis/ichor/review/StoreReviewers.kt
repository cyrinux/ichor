package name.levis.ichor.review

import android.app.Activity
import android.content.Context

/** The open-source builds come from no store: nothing to review the app on. */
@Suppress("UNUSED_PARAMETER")
fun createStoreReviewer(context: Context): StoreReviewer = NoStoreReviewer

private object NoStoreReviewer : StoreReviewer {
    override val available = false

    override fun request(activity: Activity) = Unit

    override fun openListing(context: Context) = Unit
}
