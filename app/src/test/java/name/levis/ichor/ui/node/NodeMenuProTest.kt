package name.levis.ichor.ui.node

import name.levis.ichor.data.ProFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NodeMenuProTest {
    @Test
    fun onlyTheCaptureEntriesCarryTheProLock() {
        assertEquals(ProFeature.CAPTURE, NodeMenuEntry.CAPTURE.proFeature)
        assertEquals(ProFeature.CAPTURE, NodeMenuEntry.CAPTURES.proFeature)
        NodeMenuEntry.entries
            .filter { it != NodeMenuEntry.CAPTURE && it != NodeMenuEntry.CAPTURES }
            .forEach { assertNull(it.name, it.proFeature) }
    }
}
