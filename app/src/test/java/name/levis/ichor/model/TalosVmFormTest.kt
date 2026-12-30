package name.levis.ichor.model

import name.levis.ichor.data.TalosJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosVmFormTest {
    // A NodeVMOptions answer (go/ichorgo/talos_vm_config.go), invented; a field from the future.
    private val optionsJson = """
        {"pools":[{"name":"pool-a"},{"name":"pool-b"}],
         "libraries":[{"name":"images","images":["guest.qcow2","installer.iso"]}],
         "links":[{"name":"eth0","kind":"physical"},{"name":"br0","kind":"bridge"}],
         "profiles":["host","legacy"],"cpus":4,"memoryBytes":4294967296,"existing":["vm1"],
         "forms":{"vm1":{"name":"vm1","cpus":2,"memoryMiB":1024,"profile":"","powerState":"stopped",
           "disks":[{"name":"root","pool":"pool-a","sizeGiB":30,"format":"raw","blank":false,"image":"images/guest.qcow2"}],
           "interfaces":[{"name":"eth0","link":"eth0","attachment":"macvtap"}],"serialConsole":false}},
         "future":1}
    """.trimIndent()

    private fun options() = TalosJson.decodeFromString(TalosVmOptions.serializer(), optionsJson)

    @Test
    fun decodesTheOptions() {
        val o = options()
        assertEquals(listOf("pool-a", "pool-b"), o.pools.map { it.name })
        assertEquals(listOf("images/guest.qcow2", "images/installer.iso"), o.images)
        assertEquals(4096L, o.memoryMiB)
        val vm1 = o.forms.getValue("vm1")
        assertFalse(vm1.running)
        assertEquals("raw", vm1.disks.single().format)
        assertTrue(vm1.complete)
    }

    @Test
    fun aNewFormFitsTheNode() {
        val form = TalosVmForm.new(options())
        assertEquals(2L, form.cpus)
        assertEquals(2048L, form.memoryMiB)
        assertTrue(form.running)
        assertTrue(form.serialConsole)
        val disk = form.disks.single()
        assertEquals("root", disk.name)
        assertEquals("pool-a", disk.pool)
        assertTrue(disk.blank)
        // The bridge comes first, joined as a bridge.
        assertEquals(TalosVmFormInterface("eth0", "br0", "bridge"), form.interfaces.single())
        assertFalse(form.complete) // no name yet
        assertTrue(form.copy(name = "vm2").complete)

        val small = TalosVmForm.new(TalosVmOptions(cpus = 1, memoryBytes = 512L * 1024 * 1024))
        assertEquals(1L, small.cpus)
        assertEquals(512L, small.memoryMiB)
        assertTrue(small.disks.isEmpty())
        assertTrue(small.interfaces.isEmpty())
    }

    @Test
    fun newDisksAndInterfacesGetFreeNames() {
        var form = TalosVmForm.new(options()).withNewDisk("pool-b").withNewDisk("pool-b")
        assertEquals(listOf("root", "disk1", "disk2"), form.disks.map { it.name })
        form = form.withNewInterface(TalosVmLinkOption("eth0", "physical"))
        assertEquals(listOf("eth0", "eth1"), form.interfaces.map { it.name })
        assertEquals("macvtap", form.interfaces.last().attachment)
    }

    @Test
    fun anIncompleteDiskOrInterfaceBlocksTheReview() {
        val base = TalosVmForm.new(options()).copy(name = "vm2")
        assertFalse(base.copy(disks = listOf(TalosVmFormDisk("d", pool = ""))).complete)
        assertFalse(base.copy(disks = listOf(TalosVmFormDisk("d", pool = "pool-a", blank = true))).complete)
        assertTrue(base.copy(disks = listOf(TalosVmFormDisk("cd", pool = "pool-a", image = "images/installer.iso"))).complete)
        assertFalse(base.copy(interfaces = listOf(TalosVmFormInterface("eth0", ""))).complete)
        assertTrue(TalosVmFormDisk(image = "images/Installer.ISO").isCdrom)
    }

    @Test
    fun theFormIsSentInGoShape() {
        val json = TalosJson.encodeToString(TalosVmForm.serializer(), TalosVmForm.new(options()).copy(name = "vm2"))
        // Go refuses unknown fields: only the form's own keys go out.
        val keys = Regex("\"(\\w+)\":").findAll(json).map { it.groupValues[1] }.toSet()
        val allowed = setOf("name", "cpus", "memoryMiB", "profile", "powerState", "disks", "interfaces", "serialConsole",
            "pool", "sizeGiB", "format", "blank", "image", "link", "attachment")
        assertTrue("unexpected keys in $json", allowed.containsAll(keys))
        assertTrue(json.contains("\"serialConsole\":true"))
    }

    @Test
    fun problemsGoUnderTheirField() {
        val cases = mapOf(
            "this node declares no storage pool (StoragePoolConfig) for the virtual machine's disks" to TalosVmFormField.GENERAL,
            "no StoragePoolConfig document declares storage pool \"nope\"" to TalosVmFormField.DISKS,
            "disk root: a disk cannot shrink (from 30 GiB to 10 GiB): Talos ignores it" to TalosVmFormField.DISKS,
            "duplicate disk name \"d\"" to TalosVmFormField.DISKS,
            "interface eth0: attachment \"tap\": choose bridge or macvtap" to TalosVmFormField.INTERFACES,
            "16 CPUs is more than the node has (8)" to TalosVmFormField.CPUS,
            "give the virtual machine at least one CPU" to TalosVmFormField.CPUS,
            "32768 MiB of memory is more than the node has (16 GiB)" to TalosVmFormField.MEMORY,
            "profile \"fast\": the node knows no such hardware profile" to TalosVmFormField.PROFILE,
            "power state \"paused\": choose running or stopped" to TalosVmFormField.POWER,
            "name \"Bad_Name\": name can only contain ASCII letters, digits and hyphens" to TalosVmFormField.NAME,
            "networking.interfaces[0]: link is required" to TalosVmFormField.INTERFACES,
            "disks[0]: no StoragePoolConfig document declares storage pool \"nope\"" to TalosVmFormField.DISKS,
            "something else" to TalosVmFormField.GENERAL,
        )
        cases.forEach { (problem, field) -> assertEquals(problem, field, talosVmProblemField(problem)) }
        val grouped = talosVmProblemsByField(cases.keys.toList())
        assertEquals(6, grouped.getValue(TalosVmFormField.DISKS).size + grouped.getValue(TalosVmFormField.INTERFACES).size)
    }
}
