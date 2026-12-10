package name.levis.ichor.ui.pod

import name.levis.ichor.model.KubePod
import name.levis.ichor.model.PodActionId
import name.levis.ichor.model.PodActionItem
import name.levis.ichor.model.PodActionTarget
import name.levis.ichor.ui.kubebrowser.KubeLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PodActionRunTest {
    private val pod = KubePod("shop", "web-5d8f-abcde", restarts = 2)

    /** A runner recording what each action did, and whether it left through `leave` first. */
    private class Recorder {
        val calls = mutableListOf<String>()
        var left = 0

        val runner = PodActionRunner(
            navigation = PodNavigation(
                links = KubeLinks(
                    onObject = { calls += "yaml:${it.namespace}/${it.name}" },
                    onPortForward = { ns, p -> calls += "forward:$ns/$p" },
                    onShell = { ns, p, c -> calls += "shell:$ns/$p/$c" },
                    onLogSearch = { calls += "logSearch:$it" },
                ),
                onFlows = { ns, p -> calls += "flows:$ns/$p" },
                onWorkload = { kind, ns, name -> calls += "workload:$kind/$ns/$name" },
                onNode = { calls += "node:$it" },
            ),
            leave = { go ->
                left++
                go()
            },
            pin = { t, label -> calls += "pin:${t.name}:$label" },
            share = { calls += "share:${it.name}" },
            addToHome = { t, _ -> calls += "home:${t.name}" },
            copyName = { calls += "copy:$it" },
            logSearchQuery = { ns, p -> "{namespace=\"$ns\",pod=\"$p\"}" },
            confirmDelete = { calls += "delete:${it.name}" },
        )
    }

    private fun item(id: PodActionId, enabled: Boolean = true): PodActionItem {
        val target = when (id) {
            PodActionId.OPEN_OWNER -> PodActionTarget("Deployment", "shop", "web")
            PodActionId.OPEN_NODE -> PodActionTarget("Node", "", "worker-1")
            else -> null
        }
        return PodActionItem(id.wire, enabled = enabled, target = target)
    }

    @Test
    fun everyActionDoesExactlyOneThing() {
        PodActionId.entries.forEach { id ->
            val r = Recorder()
            val sheets = mutableListOf<PodSheetMode>()
            r.runner.run(item(id), pod, onSheet = { sheets += it }, container = "app")
            assertEquals("$id: ${r.calls} $sheets", 1, r.calls.size + sheets.size)
        }
    }

    @Test
    fun observeActionsSwitchTheSheet() {
        val expected = mapOf(
            PodActionId.LOGS to PodSheetMode.LOGS,
            PodActionId.PREVIOUS_LOGS to PodSheetMode.PREVIOUS_LOGS,
            PodActionId.EVENTS to PodSheetMode.EVENTS,
            PodActionId.EXPLAIN to PodSheetMode.EXPLAIN,
        )
        expected.forEach { (id, mode) ->
            val sheets = mutableListOf<PodSheetMode>()
            Recorder().runner.run(item(id), pod, onSheet = { sheets += it })
            assertEquals(listOf(mode), sheets)
        }
    }

    @Test
    fun navigationsCloseTheSheetsFirst() {
        val leaving = listOf(
            PodActionId.LOG_SEARCH,
            PodActionId.LIVE_FLOWS,
            PodActionId.SHELL,
            PodActionId.PORT_FORWARD,
            PodActionId.YAML,
            PodActionId.OPEN_OWNER,
            PodActionId.OPEN_NODE,
        )
        PodActionId.entries.forEach { id ->
            val r = Recorder()
            r.runner.run(item(id), pod, onSheet = {})
            assertEquals("$id", if (id in leaving) 1 else 0, r.left)
        }
    }

    @Test
    fun actionsReachTheirTargets() {
        fun callOf(id: PodActionId): String {
            val r = Recorder()
            r.runner.run(item(id), pod, onSheet = {}, container = "app")
            return r.calls.single()
        }
        assertEquals("shell:shop/web-5d8f-abcde/app", callOf(PodActionId.SHELL))
        assertEquals("yaml:shop/web-5d8f-abcde", callOf(PodActionId.YAML))
        assertEquals("forward:shop/web-5d8f-abcde", callOf(PodActionId.PORT_FORWARD))
        assertEquals("flows:shop/web-5d8f-abcde", callOf(PodActionId.LIVE_FLOWS))
        assertEquals("workload:Deployment/shop/web", callOf(PodActionId.OPEN_OWNER))
        assertEquals("node:worker-1", callOf(PodActionId.OPEN_NODE))
        assertEquals("logSearch:{namespace=\"shop\",pod=\"web-5d8f-abcde\"}", callOf(PodActionId.LOG_SEARCH))
        assertEquals("pin:web-5d8f-abcde:web-5d8f-abcde", callOf(PodActionId.PIN))
        assertEquals("copy:web-5d8f-abcde", callOf(PodActionId.COPY_NAME))
        assertEquals("delete:web-5d8f-abcde", callOf(PodActionId.DELETE))
    }

    @Test
    fun aDisabledOrUnknownActionDoesNothing() {
        val r = Recorder()
        val sheets = mutableListOf<PodSheetMode>()
        r.runner.run(item(PodActionId.DELETE, enabled = false), pod, onSheet = { sheets += it })
        r.runner.run(item(PodActionId.SHELL, enabled = false), pod, onSheet = { sheets += it })
        r.runner.run(PodActionItem("evict"), pod, onSheet = { sheets += it })
        assertTrue(r.calls.isEmpty() && sheets.isEmpty() && r.left == 0)
    }

    @Test
    fun everyActionHasALabelAndAnIcon() {
        PodActionId.entries.forEach { id ->
            assertNotEquals("$id", 0, podActionLabel(id))
            assertNotEquals("$id", "", podActionIcon(id).name)
        }
    }

    @Test
    fun groupsFollowTheCoreOrder() {
        val items = listOf(
            PodActionItem("logs", group = "observe"),
            PodActionItem("events", group = "observe"),
            PodActionItem("shell", group = "act"),
            PodActionItem("pin", group = "share"),
            PodActionItem("delete", group = "danger"),
        )
        val groups = groupedPodActions(items).map { g -> g.map { it.id } }
        assertEquals(listOf(listOf("logs", "events"), listOf("shell"), listOf("pin"), listOf("delete")), groups)
        assertEquals(emptyList<List<PodActionItem>>(), groupedPodActions(emptyList()))
    }
}
