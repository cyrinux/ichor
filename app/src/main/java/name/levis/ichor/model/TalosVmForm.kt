package name.levis.ichor.model

import kotlinx.serialization.Serializable

// Mirrors go/ichorgo/talos_vm_config.go (NodeVMOptions, NodeVMConfigDraft, NodeVMConfigRemove):
// a Talos virtual machine (Talos 1.15) is a VirtualMachineConfig document of the node's machine
// config, so creating, editing or removing one is a machine config change, reviewed and tried
// in the machine config editor. Every default here is Go's zero value: TalosJson leaves
// defaults out of what it sends.

/** What a node offers a new or edited VM (os:admin). */
@Serializable
data class TalosVmOptions(
    val pools: List<TalosVmPoolOption> = emptyList(),
    val libraries: List<TalosVmLibraryOption> = emptyList(),
    val links: List<TalosVmLinkOption> = emptyList(),
    val profiles: List<String> = emptyList(),
    /** The node's CPUs, 0 when unknown. */
    val cpus: Long = 0,
    /** The node's memory, 0 when unknown. */
    val memoryBytes: Long = 0,
    /** The VMs the node's config declares. */
    val existing: List<String> = emptyList(),
    /** The existing VMs as the form shows them, by name: the Edit sheet's prefill. */
    val forms: Map<String, TalosVmForm> = emptyMap(),
) {
    /** The node's memory in MiB, 0 when unknown. */
    val memoryMiB: Long get() = memoryBytes / MIB

    /** "library/file" of every file of every content library, for the disk's image picker. */
    val images: List<String> get() = libraries.flatMap { lib -> lib.images.map { "${lib.name}/$it" } }

    private companion object {
        const val MIB = 1024L * 1024L
    }
}

@Serializable
data class TalosVmPoolOption(val name: String = "")

@Serializable
data class TalosVmLibraryOption(val name: String = "", val images: List<String> = emptyList())

/** A link a VM interface can attach to; [kind] is physical or bridge. */
@Serializable
data class TalosVmLinkOption(val name: String = "", val kind: String = "") {
    val isBridge: Boolean get() = kind == TalosVmForm.ATTACH_BRIDGE
}

/** The short form Go turns into a VirtualMachineConfig document (NodeVMConfigDraft's formJSON). */
@Serializable
data class TalosVmForm(
    val name: String = "",
    val cpus: Long = 0,
    val memoryMiB: Long = 0,
    /** "" is the builtin host profile. */
    val profile: String = "",
    /** running or stopped. */
    val powerState: String = "",
    val disks: List<TalosVmFormDisk> = emptyList(),
    val interfaces: List<TalosVmFormInterface> = emptyList(),
    val serialConsole: Boolean = false,
) {
    val running: Boolean get() = powerState != POWER_STOPPED

    /** The form names what Go needs: a name, CPUs, memory, a pool per disk, a link per interface. */
    val complete: Boolean
        get() = name.isNotBlank() && cpus > 0 && memoryMiB > 0 &&
            disks.all { it.pool.isNotBlank() && (it.image.isNotBlank() || it.sizeGiB > 0) } &&
            interfaces.all { it.link.isNotBlank() }

    /** A disk named apart from the others: root first, then disk1, disk2… */
    fun withNewDisk(pool: String): TalosVmForm {
        val name = freeName(disks.map { it.name }, ROOT_DISK, DISK_PREFIX)
        return copy(disks = disks + TalosVmFormDisk(name = name, pool = pool, sizeGiB = DEFAULT_DISK_GIB, blank = true))
    }

    /** An interface named apart from the others (eth0, eth1…), on [link]: bridged on a bridge, macvtap otherwise. */
    fun withNewInterface(link: TalosVmLinkOption?): TalosVmForm {
        val name = freeName(interfaces.map { it.name }, null, IFACE_PREFIX)
        return copy(interfaces = interfaces + TalosVmFormInterface(name, link?.name.orEmpty(), attachmentFor(link)))
    }

    companion object {
        const val POWER_RUNNING = "running"
        const val POWER_STOPPED = "stopped"
        const val ATTACH_BRIDGE = "bridge"
        const val ATTACH_MACVTAP = "macvtap"
        private const val ROOT_DISK = "root"
        private const val DISK_PREFIX = "disk"
        private const val IFACE_PREFIX = "eth"
        private const val DEFAULT_CPUS = 2L
        private const val DEFAULT_MEMORY_MIB = 2048L
        private const val DEFAULT_DISK_GIB = 20L

        /** The attachment that fits [link]: a bridge is joined, a physical link gets a macvtap. */
        fun attachmentFor(link: TalosVmLinkOption?): String = if (link?.isBridge == true) ATTACH_BRIDGE else ATTACH_MACVTAP

        /**
         * A new VM on a node with [options]: 2 CPUs and 2 GiB (less when the node has less), a
         * 20 GiB blank root disk on the first pool, one interface on the first bridge (else the
         * first link), running, with a serial console.
         */
        fun new(options: TalosVmOptions): TalosVmForm {
            val cpus = if (options.cpus > 0) minOf(DEFAULT_CPUS, options.cpus) else DEFAULT_CPUS
            val memory = if (options.memoryMiB > 0) minOf(DEFAULT_MEMORY_MIB, options.memoryMiB) else DEFAULT_MEMORY_MIB
            val link = options.links.firstOrNull { it.isBridge } ?: options.links.firstOrNull()
            var form = TalosVmForm(cpus = cpus, memoryMiB = memory, powerState = POWER_RUNNING, serialConsole = true)
            options.pools.firstOrNull()?.let { form = form.withNewDisk(it.name) }
            if (link != null) form = form.withNewInterface(link)
            return form
        }

        private fun freeName(taken: List<String>, first: String?, prefix: String): String {
            if (first != null && first !in taken) return first
            return generateSequence(if (first != null) 1 else 0) { it + 1 }.map { "$prefix$it" }.first { it !in taken }
        }
    }
}

/** One disk: a [blank] one of [sizeGiB], or one made from [image] ("library/file"; a .iso is a cdrom). */
@Serializable
data class TalosVmFormDisk(
    val name: String = "",
    val pool: String = "",
    val sizeGiB: Long = 0,
    /** "" keeps qcow2 (or what the edited disk had). */
    val format: String = "",
    val blank: Boolean = false,
    val image: String = "",
) {
    /** An ISO is attached as a cdrom: it has no size of its own. */
    val isCdrom: Boolean get() = image.lowercase().endsWith(".iso")
}

/** One interface on [link]: [attachment] bridge or macvtap. */
@Serializable
data class TalosVmFormInterface(val name: String = "", val link: String = "", val attachment: String = "")

/** NodeVMConfigDraft's answer: with [problems] there is no [draft]. */
@Serializable
data class TalosVmConfigDraft(
    val document: String = "",
    val draft: String = "",
    val same: Boolean = false,
    val needsReboot: Boolean = false,
    /** The VM exists: the document replaces it. */
    val edit: Boolean = false,
    val problems: List<String> = emptyList(),
)

/** NodeVMConfigRemove's answer; [notes] say the disk volumes stay on their pool. */
@Serializable
data class TalosVmConfigRemoval(val draft: String = "", val needsReboot: Boolean = false, val notes: List<String> = emptyList())

/** Where the form shows a problem from the Go core: under the field it concerns, or at the top. */
enum class TalosVmFormField { GENERAL, NAME, CPUS, MEMORY, PROFILE, POWER, DISKS, INTERFACES }

/**
 * The field a Go problem concerns, from the way Go and the machinery word them ("disk root: …",
 * "interface eth0: …", "4 CPUs is more than…", "…declares storage pool …"); anything else, like a
 * node without any storage pool, is general.
 */
fun talosVmProblemField(problem: String): TalosVmFormField {
    val p = problem.trim().lowercase()
    return when {
        p.startsWith("this node declares no storage pool") -> TalosVmFormField.GENERAL
        p.startsWith("disk") || p.contains("disk name") || p.contains("storage pool") ||
            p.startsWith("image ") || p.startsWith("format ") -> TalosVmFormField.DISKS
        p.startsWith("interface") || p.startsWith("networking") || p.contains("interface name") -> TalosVmFormField.INTERFACES
        p.startsWith("profile ") -> TalosVmFormField.PROFILE
        p.startsWith("power state") -> TalosVmFormField.POWER
        p.contains("cpu") -> TalosVmFormField.CPUS
        p.contains("memory") -> TalosVmFormField.MEMORY
        p.startsWith("name") || p.contains("can only contain") -> TalosVmFormField.NAME
        else -> TalosVmFormField.GENERAL
    }
}

/** [problems] by the field they concern, in order. */
fun talosVmProblemsByField(problems: List<String>): Map<TalosVmFormField, List<String>> = problems.groupBy(::talosVmProblemField)

/**
 * A VM change the machine config editor turns into its draft, then the review: the [form] of a
 * new or edited VM, or the removal of [remove].
 */
sealed interface TalosVmChange {
    data class Draft(val form: TalosVmForm) : TalosVmChange

    data class Remove(val vm: String) : TalosVmChange
}
