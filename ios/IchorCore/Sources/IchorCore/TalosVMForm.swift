import Foundation

// Mirrors go/ichorgo/talos_vm_config.go (NodeVMOptions, NodeVMConfigDraft, NodeVMConfigRemove):
// a Talos virtual machine (Talos 1.15) is a VirtualMachineConfig document of the node's machine
// config, so creating, editing or removing one is a machine config change, reviewed and tried in
// the machine config editor.

/// What a node offers a new or edited VM (os:admin).
public struct TalosVMOptions: Decodable, Equatable, Sendable {
    public let pools: [String]
    public let libraries: [TalosVMLibraryOption]
    public let links: [TalosVMLinkOption]
    public let profiles: [String]
    /// The node's CPUs, 0 when unknown.
    public let cpus: Int
    /// The node's memory, 0 when unknown.
    public let memoryBytes: Int64
    /// The VMs the node's config declares.
    public let existing: [String]
    /// The existing VMs as the form shows them, by name: the Edit sheet's prefill.
    public let forms: [String: TalosVMForm]

    public init(
        pools: [String] = [], libraries: [TalosVMLibraryOption] = [], links: [TalosVMLinkOption] = [],
        profiles: [String] = [], cpus: Int = 0, memoryBytes: Int64 = 0, existing: [String] = [],
        forms: [String: TalosVMForm] = [:]
    ) {
        self.pools = pools
        self.libraries = libraries
        self.links = links
        self.profiles = profiles
        self.cpus = cpus
        self.memoryBytes = memoryBytes
        self.existing = existing
        self.forms = forms
    }

    private struct Pool: Decodable { let name: String? }

    private enum CodingKeys: String, CodingKey {
        case pools, libraries, links, profiles, cpus, memoryBytes, existing, forms
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let pools: [Pool] = try c.field(.pools, [])
        self.init(
            pools: pools.compactMap(\.name), libraries: try c.field(.libraries, []), links: try c.field(.links, []),
            profiles: try c.field(.profiles, []), cpus: try c.field(.cpus, 0),
            memoryBytes: try c.field(.memoryBytes, 0), existing: try c.field(.existing, []),
            forms: try c.field(.forms, [:]))
    }

    /// The node's memory in MiB, 0 when unknown.
    public var memoryMiB: Int { Int(memoryBytes / (1024 * 1024)) }

    /// "library/file" of every file of every content library, for the disk's image picker.
    public var images: [String] { libraries.flatMap { lib in lib.images.map { "\(lib.name)/\($0)" } } }
}

public struct TalosVMLibraryOption: Decodable, Equatable, Sendable {
    public let name: String
    public let images: [String]

    public init(name: String, images: [String] = []) {
        self.name = name
        self.images = images
    }

    private enum CodingKeys: String, CodingKey { case name, images }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.init(name: try c.field(.name, ""), images: try c.field(.images, []))
    }
}

/// A link a VM interface can attach to; `kind` is physical or bridge.
public struct TalosVMLinkOption: Decodable, Equatable, Hashable, Sendable {
    public let name: String
    public let kind: String

    public init(name: String, kind: String) {
        self.name = name
        self.kind = kind
    }

    private enum CodingKeys: String, CodingKey { case name, kind }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.init(name: try c.field(.name, ""), kind: try c.field(.kind, ""))
    }

    public var isBridge: Bool { kind == TalosVMForm.attachBridge }
}

/// The short form Go turns into a VirtualMachineConfig document (NodeVMConfigDraft's formJSON).
public struct TalosVMForm: Codable, Equatable, Hashable, Sendable {
    public static let powerRunning = "running"
    public static let powerStopped = "stopped"
    public static let attachBridge = "bridge"
    public static let attachMacvtap = "macvtap"

    public var name: String
    public var cpus: Int
    public var memoryMiB: Int
    /// "" is the builtin host profile.
    public var profile: String
    /// running or stopped.
    public var powerState: String
    public var disks: [TalosVMFormDisk]
    public var interfaces: [TalosVMFormInterface]
    public var serialConsole: Bool

    public init(
        name: String = "", cpus: Int = 0, memoryMiB: Int = 0, profile: String = "", powerState: String = "",
        disks: [TalosVMFormDisk] = [], interfaces: [TalosVMFormInterface] = [], serialConsole: Bool = false
    ) {
        self.name = name
        self.cpus = cpus
        self.memoryMiB = memoryMiB
        self.profile = profile
        self.powerState = powerState
        self.disks = disks
        self.interfaces = interfaces
        self.serialConsole = serialConsole
    }

    private enum CodingKeys: String, CodingKey {
        case name, cpus, memoryMiB, profile, powerState, disks, interfaces, serialConsole
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.init(
            name: try c.field(.name, ""), cpus: try c.field(.cpus, 0), memoryMiB: try c.field(.memoryMiB, 0),
            profile: try c.field(.profile, ""), powerState: try c.field(.powerState, ""),
            disks: try c.field(.disks, []), interfaces: try c.field(.interfaces, []),
            serialConsole: try c.field(.serialConsole, false))
    }

    /// A new VM on a node with `options`: 2 CPUs and 2 GiB (less when the node has less), a 20 GiB
    /// blank root disk on the first pool, one interface on the first bridge (else the first link),
    /// running, with a serial console.
    public static func new(_ options: TalosVMOptions) -> TalosVMForm {
        let cpus = options.cpus > 0 ? min(2, options.cpus) : 2
        let memory = options.memoryMiB > 0 ? min(2048, options.memoryMiB) : 2048
        var form = TalosVMForm(cpus: cpus, memoryMiB: memory, powerState: powerRunning, serialConsole: true)
        if let pool = options.pools.first { form.addDisk(pool: pool) }
        if let link = options.links.first(where: \.isBridge) ?? options.links.first { form.addInterface(link: link) }
        return form
    }

    public var running: Bool {
        get { powerState != Self.powerStopped }
        set { powerState = newValue ? Self.powerRunning : Self.powerStopped }
    }

    /// The form names what Go needs: a name, CPUs, memory, a pool per disk, a link per interface.
    public var isComplete: Bool {
        !name.trimmingCharacters(in: .whitespaces).isEmpty && cpus > 0 && memoryMiB > 0
            && disks.allSatisfy { !$0.pool.isEmpty && (!$0.image.isEmpty || $0.sizeGiB > 0) }
            && interfaces.allSatisfy { !$0.link.isEmpty }
    }

    /// A disk named apart from the others (root first, then disk1, disk2…): blank, 20 GiB, on `pool`.
    public mutating func addDisk(pool: String) {
        let name = Self.freeName(disks.map(\.name), first: "root", prefix: "disk")
        disks.append(TalosVMFormDisk(name: name, pool: pool, sizeGiB: 20, blank: true))
    }

    /// An interface named apart from the others (eth0, eth1…) on `link`: bridged on a bridge, macvtap otherwise.
    public mutating func addInterface(link: TalosVMLinkOption?) {
        let name = Self.freeName(interfaces.map(\.name), first: nil, prefix: "eth")
        interfaces.append(
            TalosVMFormInterface(name: name, link: link?.name ?? "", attachment: Self.attachment(for: link)))
    }

    /// The attachment that fits `link`: a bridge is joined, a physical link gets a macvtap.
    public static func attachment(for link: TalosVMLinkOption?) -> String {
        link?.isBridge == true ? attachBridge : attachMacvtap
    }

    private static func freeName(_ taken: [String], first: String?, prefix: String) -> String {
        if let first, !taken.contains(first) { return first }
        var n = first == nil ? 0 : 1
        while taken.contains("\(prefix)\(n)") { n += 1 }
        return "\(prefix)\(n)"
    }
}

/// One disk: a `blank` one of `sizeGiB`, or one made from `image` ("library/file"; a .iso is a cdrom).
public struct TalosVMFormDisk: Codable, Equatable, Hashable, Sendable {
    public var name: String
    public var pool: String
    public var sizeGiB: Int
    /// "" keeps qcow2 (or what the edited disk had).
    public var format: String
    public var blank: Bool
    public var image: String

    public init(
        name: String = "", pool: String = "", sizeGiB: Int = 0, format: String = "", blank: Bool = false,
        image: String = ""
    ) {
        self.name = name
        self.pool = pool
        self.sizeGiB = sizeGiB
        self.format = format
        self.blank = blank
        self.image = image
    }

    private enum CodingKeys: String, CodingKey { case name, pool, sizeGiB, format, blank, image }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.init(
            name: try c.field(.name, ""), pool: try c.field(.pool, ""), sizeGiB: try c.field(.sizeGiB, 0),
            format: try c.field(.format, ""), blank: try c.field(.blank, false), image: try c.field(.image, ""))
    }

    /// An ISO is attached as a cdrom: it has no size of its own.
    public var isCdrom: Bool { image.lowercased().hasSuffix(".iso") }

    /// The disk's source: "" for a blank disk, else a content library's "library/file".
    public var source: String {
        get { image }
        set {
            image = newValue
            blank = newValue.isEmpty
        }
    }
}

/// One interface on `link`: `attachment` bridge or macvtap.
public struct TalosVMFormInterface: Codable, Equatable, Hashable, Sendable {
    public var name: String
    public var link: String
    public var attachment: String

    public init(name: String = "", link: String = "", attachment: String = "") {
        self.name = name
        self.link = link
        self.attachment = attachment
    }

    private enum CodingKeys: String, CodingKey { case name, link, attachment }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.init(name: try c.field(.name, ""), link: try c.field(.link, ""), attachment: try c.field(.attachment, ""))
    }
}

/// NodeVMConfigDraft's answer: with `problems` there is no `draft`.
public struct TalosVMConfigDraft: Decodable, Equatable, Sendable {
    public let document: String
    public let draft: String
    public let same: Bool
    public let needsReboot: Bool
    /// The VM exists: the document replaces it.
    public let edit: Bool
    public let problems: [String]

    private enum CodingKeys: String, CodingKey { case document, draft, same, needsReboot, edit, problems }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        document = try c.field(.document, "")
        draft = try c.field(.draft, "")
        same = try c.field(.same, false)
        needsReboot = try c.field(.needsReboot, false)
        edit = try c.field(.edit, false)
        problems = try c.field(.problems, [])
    }
}

/// NodeVMConfigRemove's answer; `notes` say the disk volumes stay on their pool.
public struct TalosVMConfigRemoval: Decodable, Equatable, Sendable {
    public let draft: String
    public let needsReboot: Bool
    public let notes: [String]

    private enum CodingKeys: String, CodingKey { case draft, needsReboot, notes }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        draft = try c.field(.draft, "")
        needsReboot = try c.field(.needsReboot, false)
        notes = try c.field(.notes, [])
    }
}

/// Where the form shows a problem from the Go core: under the field it concerns, or at the top.
public enum TalosVMFormField: String, CaseIterable, Sendable {
    case general, name, cpus, memory, profile, power, disks, interfaces

    /// The field a Go problem concerns, from the way Go and the machinery word them ("disk root:
    /// …", "interface eth0: …", "4 CPUs is more than…", "…declares storage pool …"); anything else,
    /// like a node without any storage pool, is general.
    public init(problem: String) {
        let p = problem.trimmingCharacters(in: .whitespaces).lowercased()
        if p.hasPrefix("this node declares no storage pool") {
            self = .general
        } else if p.hasPrefix("disk") || p.contains("disk name") || p.contains("storage pool") || p.hasPrefix("image ")
            || p.hasPrefix("format ")
        {
            self = .disks
        } else if p.hasPrefix("interface") || p.hasPrefix("networking") || p.contains("interface name") {
            self = .interfaces
        } else if p.hasPrefix("profile ") {
            self = .profile
        } else if p.hasPrefix("power state") {
            self = .power
        } else if p.contains("cpu") {
            self = .cpus
        } else if p.contains("memory") {
            self = .memory
        } else if p.hasPrefix("name") || p.contains("can only contain") {
            self = .name
        } else {
            self = .general
        }
    }

    /// `problems` by the field they concern, in order.
    public static func grouped(_ problems: [String]) -> [TalosVMFormField: [String]] {
        Dictionary(grouping: problems, by: TalosVMFormField.init(problem:))
    }
}

/// A VM change the machine config editor turns into its draft, then the review: the form of a new
/// or edited VM, or the removal of a VM.
public enum TalosVMConfigChange: Hashable, Sendable {
    case draft(TalosVMForm)
    case remove(String)
}
