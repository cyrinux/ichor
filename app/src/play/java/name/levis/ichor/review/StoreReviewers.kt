package name.levis.ichor.review

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.google.android.play.core.review.ReviewManagerFactory

/** Google Play's in-app review card. */
fun createStoreReviewer(context: Context): StoreReviewer = PlayStoreReviewer(context.applicationContext)

private class PlayStoreReviewer(private val context: Context) : StoreReviewer {
    private val manager by lazy { ReviewManagerFactory.create(context) }

    override val available = true

    override fun request(activity: Activity) {
        // No Play Store, or a build Play did not install: the request fails, nothing shows.
        manager.requestReviewFlow().addOnCompleteListener { task ->
            if (task.isSuccessful && !activity.isFinishing) manager.launchReviewFlow(activity, task.result)
        }
    }

    override fun openListing(context: Context) {
        val id = context.packageName
        val market = Intent(Intent.ACTION_VIEW, "market://details?id=$id".toUri()).setPackage(PLAY_STORE)
        val web = Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$id".toUri())
        listOf(market, web).forEach { intent ->
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
                // No Play Store app: the web listing next.
            }
        }
    }
}

private const val PLAY_STORE = "com.android.vending"
