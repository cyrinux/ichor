package name.levis.ichor.data

import android.app.Activity
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The open-source builds sell no subscription: Plus is never on sale and never entitled. */
@Suppress("UNUSED_PARAMETER")
fun createPlusStore(context: Context, entitlement: PlusEntitlement): PlusStore = NoPlusStore

private object NoPlusStore : PlusStore {
    override val state: StateFlow<PlusState> = MutableStateFlow(PlusState.Unavailable).asStateFlow()
    override val entitled: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
    override val result: StateFlow<PurchaseResult?> = MutableStateFlow(null)

    override suspend fun refresh() = Unit

    override fun subscribe(activity: Activity, basePlanId: String) = Unit

    override fun dismiss() = Unit
}
