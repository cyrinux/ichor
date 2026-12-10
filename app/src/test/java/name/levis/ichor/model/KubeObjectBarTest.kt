package name.levis.ichor.model

import name.levis.ichor.model.KubeObjectAction.COPY
import name.levis.ichor.model.KubeObjectAction.DELETE
import name.levis.ichor.model.KubeObjectAction.EDIT
import name.levis.ichor.model.KubeObjectAction.POD_ACTIONS
import name.levis.ichor.model.KubeObjectAction.REFRESH
import name.levis.ichor.model.KubeObjectAction.SCALE
import name.levis.ichor.model.KubeObjectAction.SHARE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KubeObjectBarTest {

    @Test
    fun defaultKeepsThreeIconsSoTheNameFits() {
        val bar = KubeObjectAction.bar.default
        assertEquals(listOf(EDIT, REFRESH, COPY), bar.icons)
        assertEquals(listOf(SHARE, POD_ACTIONS, SCALE, DELETE), bar.menu)
        assertTrue(bar.isDefault)
    }

    @Test
    fun encodeRoundTrips() {
        val bar = KubeObjectAction.bar.default.toBar(POD_ACTIONS).toMenu(COPY)
        assertEquals("EDIT,REFRESH,POD_ACTIONS|COPY,SHARE,SCALE,DELETE", bar.encode())
        assertEquals(bar, KubeObjectAction.bar.parse(bar.encode()))
    }

    @Test
    fun deleteJoinsASavedBarInItsMenu() {
        val saved = KubeObjectAction.bar.parse("EDIT,REFRESH,COPY|SHARE,POD_ACTIONS")
        assertEquals(listOf(SHARE, POD_ACTIONS, SCALE, DELETE), saved.menu)
    }

    @Test
    fun aSavedLogsOrPortForwardBecomesPodActionsInItsPlace() {
        val saved = KubeObjectAction.bar.parse("EDIT,LOGS,REFRESH|COPY,SHARE,PORT_FORWARD,SCALE,DELETE")
        assertEquals(listOf(EDIT, POD_ACTIONS, REFRESH), saved.icons)
        assertEquals(listOf(COPY, SHARE, SCALE, DELETE), saved.menu)
    }

    @Test
    fun logsAndPortForwardBothSavedGiveOnePodActions() {
        val saved = KubeObjectAction.bar.parse("EDIT,REFRESH,COPY|SHARE,LOGS,PORT_FORWARD,SCALE,DELETE")
        assertEquals(listOf(SHARE, POD_ACTIONS, SCALE, DELETE), saved.menu)
        assertEquals(1, saved.order.count { it == POD_ACTIONS })
    }

    @Test
    fun portForwardAsAnIconAndLogsInTheMenuKeepsTheIcon() {
        val saved = KubeObjectAction.bar.parse("EDIT,PORT_FORWARD|REFRESH,COPY,SHARE,LOGS,SCALE,DELETE")
        assertEquals(listOf(EDIT, POD_ACTIONS), saved.icons)
        assertEquals(listOf(REFRESH, COPY, SHARE, SCALE, DELETE), saved.menu)
    }

    @Test
    fun podActionsJoinsABarSavedBeforeLogsExistedAtTheEndOfItsMenu() {
        val saved = KubeObjectAction.bar.parse("EDIT,REFRESH,COPY|SHARE,SCALE,DELETE")
        assertEquals(listOf(EDIT, REFRESH, COPY), saved.icons)
        assertEquals(listOf(SHARE, SCALE, DELETE, POD_ACTIONS), saved.menu)
    }
}
