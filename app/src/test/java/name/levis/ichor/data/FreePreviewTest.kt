package name.levis.ichor.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FreePreviewTest {
    @Test
    fun previewRemovesOnlyTheEarlyBuyerSource() {
        assertTrue(accessOf(true, legacy = true, plus = false, owned = emptySet()).pro)
        assertFalse(accessOf(true, legacy = true, plus = false, owned = emptySet(), previewFree = true).pro)
        // Purchases and Plus still count while previewing.
        assertTrue(accessOf(true, legacy = true, plus = true, owned = emptySet(), previewFree = true).pro)
        assertTrue(accessOf(true, legacy = true, plus = false, owned = setOf(PRO_LIFETIME_ID), previewFree = true).pro)
        assertEquals(3, accessOf(true, legacy = true, plus = false, owned = setOf(CLUSTER_PACK_A_ID), previewFree = true).extraClusters)
    }

    @Test
    fun previewNeverGrantsAccess() {
        listOf(true, false).forEach { legacy ->
            listOf(true, false).forEach { plus ->
                listOf(emptySet(), setOf(PRO_LIFETIME_ID), setOf(CLUSTER_PACK_B_ID)).forEach { owned ->
                    val without = accessOf(true, legacy, plus, owned)
                    val with = accessOf(true, legacy, plus, owned, previewFree = true)
                    assertTrue(!with.pro || without.pro)
                    assertTrue(with.extraClusters <= without.extraClusters)
                }
            }
        }
    }

    @Test
    fun withoutThePaywallPreviewChangesNothing() {
        assertSame(Access.UNLIMITED, accessOf(false, legacy = false, plus = false, owned = emptySet(), previewFree = true))
    }

    @Test
    fun theSwitchIsReadOnlyBehindThePaywall() {
        val entitlements = Entitlements(
            paywall = false,
            legacy = { false },
            plus = { MutableStateFlow(false) },
            owned = { MutableStateFlow(emptySet()) },
            preview = { error("preview read") },
        )
        assertNull(entitlements.freePreview)
    }

    @Test
    fun turningItOnDropsAnEarlyBuyerToFreeUntilTheyBuy() = runTest {
        val owned = MutableStateFlow(emptySet<String>())
        val preview = FreePreview(MemoryPrefs())
        val entitlements = Entitlements(
            paywall = true,
            legacy = { true },
            plus = { MutableStateFlow(false) },
            owned = { owned },
            scope = backgroundScope,
            preview = { preview },
        )
        assertTrue(entitlements.access.value.pro)

        preview.set(true)
        runCurrent()
        assertFalse(entitlements.access.value.pro)
        // Still an early buyer: only the access ignores it.
        assertTrue(entitlements.earlyBuyer)

        owned.value = setOf(PRO_LIFETIME_ID)
        runCurrent()
        assertTrue(entitlements.access.value.pro)

        owned.value = emptySet()
        preview.set(false)
        runCurrent()
        assertTrue(entitlements.access.value.pro)
    }

    @Test
    fun theSwitchRemembersItsState() {
        val prefs = MemoryPrefs()
        FreePreview(prefs).apply {
            assertFalse(revealed.value)
            reveal()
            set(true)
        }
        val again = FreePreview(prefs)
        assertTrue(again.revealed.value)
        assertTrue(again.on.value)
    }
}
