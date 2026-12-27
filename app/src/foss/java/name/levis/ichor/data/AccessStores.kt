package name.levis.ichor.data

import android.app.Activity
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The open-source builds sell nothing and lock nothing: no product is ever on sale or owned. */
@Suppress("UNUSED_PARAMETER")
fun createAccessStore(context: Context, owned: OwnedProducts): AccessStore = NoAccessStore

private object NoAccessStore : AccessStore {
    override val state: StateFlow<StoreState> = MutableStateFlow(StoreState.Unavailable).asStateFlow()
    override val owned: StateFlow<Set<String>> = MutableStateFlow(emptySet<String>()).asStateFlow()
    override val result: StateFlow<PurchaseResult?> = MutableStateFlow(null)

    override suspend fun refresh() = Unit

    override fun buy(activity: Activity, productId: String) = Unit

    override fun dismiss() = Unit
}
