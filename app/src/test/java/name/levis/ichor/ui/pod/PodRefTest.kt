package name.levis.ichor.ui.pod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodRefTest {

    @Test
    fun splitsOnTheFirstSlash() {
        assertEquals("shop" to "cart-7d9f-x2k", podRef("shop/cart-7d9f-x2k"))
    }

    @Test
    fun aValueWithoutASlashIsNoPod() {
        assertNull(podRef("cart-7d9f-x2k"))
        assertNull(podRef(""))
    }

    @Test
    fun anEmptySideIsNoPod() {
        assertNull(podRef("shop/"))
        assertNull(podRef("/cart-7d9f-x2k"))
        assertNull(podRef("/"))
    }

    @Test
    fun aNameWithAnotherSlashIsNoPod() {
        assertNull(podRef("shop/cart/extra"))
    }

    @Test
    fun aLogLineNamesItsPodWithItsNamespace() {
        assertEquals("shop" to "cart-7d9f-x2k", logLinePod(mapOf("pod" to "cart-7d9f-x2k", "namespace" to "shop")))
        assertEquals(
            "shop" to "cart-7d9f-x2k",
            logLinePod(mapOf("kubernetes_pod_name" to "cart-7d9f-x2k", "kubernetes_namespace_name" to "shop")),
        )
    }

    @Test
    fun aLogLineWithoutItsNamespaceNamesNoPod() {
        assertNull(logLinePod(mapOf("pod" to "cart-7d9f-x2k")))
        assertNull(logLinePod(mapOf("namespace" to "shop")))
        assertNull(logLinePod(mapOf("pod" to "", "namespace" to "shop")))
        assertNull(logLinePod(emptyMap()))
    }
}
