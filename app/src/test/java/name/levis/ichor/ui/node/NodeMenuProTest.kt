package name.levis.ichor.ui.node

import name.levis.ichor.data.ProFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NodeMenuProTest {
    private val actions = setOf(
        NodeMenuEntry.DEBUG_SHELL,
        NodeMenuEntry.UPGRADE,
        NodeMenuEntry.MAINTENANCE,
        NodeMenuEntry.DRAIN,
        NodeMenuEntry.CORDON,
        NodeMenuEntry.RESET,
    )

    @Test
    fun theCaptureAndTheNodeOperationsCarryTheProLock() {
        assertEquals(ProFeature.CAPTURE, NodeMenuEntry.CAPTURE.proFeature)
        assertEquals(ProFeature.CAPTURE, NodeMenuEntry.CAPTURES.proFeature)
        actions.forEach { assertEquals(it.name, ProFeature.ACTIONS, it.proFeature) }
        NodeMenuEntry.entries
            .filter { it != NodeMenuEntry.CAPTURE && it != NodeMenuEntry.CAPTURES && it !in actions }
            .forEach { assertNull(it.name, it.proFeature) }
    }
}
