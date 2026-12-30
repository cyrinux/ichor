import XCTest
@testable import IchorCore

final class TalosVMFormTests: XCTestCase {
    // A NodeVMOptions answer (go/ichorgo/talos_vm_config.go), invented; a field from the future.
    private let optionsJSON = #"""
        {"pools":[{"name":"pool-a"},{"name":"pool-b"}],
         "libraries":[{"name":"images","images":["guest.qcow2","installer.iso"]}],
         "links":[{"name":"eth0","kind":"physical"},{"name":"br0","kind":"bridge"}],
         "profiles":["host","legacy"],"cpus":4,"memoryBytes":4294967296,"existing":["vm1"],
         "forms":{"vm1":{"name":"vm1","cpus":2,"memoryMiB":1024,"profile":"","powerState":"stopped",
           "disks":[{"name":"root","pool":"pool-a","sizeGiB":30,"format":"raw","blank":false,
             "image":"images/guest.qcow2"}],
           "interfaces":[{"name":"eth0","link":"eth0","attachment":"macvtap"}],"serialConsole":false}},
         "future":1}
        """#

    private func options() throws -> TalosVMOptions { try TalosJSON.decode(TalosVMOptions.self, from: optionsJSON) }

    func testDecodesTheOptions() throws {
        let o = try options()
        XCTAssertEqual(o.pools, ["pool-a", "pool-b"])
        XCTAssertEqual(o.images, ["images/guest.qcow2", "images/installer.iso"])
        XCTAssertEqual(o.memoryMiB, 4096)
        let vm1 = try XCTUnwrap(o.forms["vm1"])
        XCTAssertFalse(vm1.running)
        XCTAssertEqual(vm1.disks.first?.format, "raw")
        XCTAssertTrue(vm1.isComplete)
    }

    func testANewFormFitsTheNode() throws {
        var form = TalosVMForm.new(try options())
        XCTAssertEqual(form.cpus, 2)
        XCTAssertEqual(form.memoryMiB, 2048)
        XCTAssertTrue(form.running)
        XCTAssertTrue(form.serialConsole)
        XCTAssertEqual(form.disks, [TalosVMFormDisk(name: "root", pool: "pool-a", sizeGiB: 20, blank: true)])
        // The bridge comes first, joined as a bridge.
        XCTAssertEqual(form.interfaces, [TalosVMFormInterface(name: "eth0", link: "br0", attachment: "bridge")])
        XCTAssertFalse(form.isComplete)  // no name yet
        form.name = "vm2"
        XCTAssertTrue(form.isComplete)
        form.running = false
        XCTAssertEqual(form.powerState, "stopped")

        let small = TalosVMForm.new(TalosVMOptions(cpus: 1, memoryBytes: 512 << 20))
        XCTAssertEqual(small.cpus, 1)
        XCTAssertEqual(small.memoryMiB, 512)
        XCTAssertTrue(small.disks.isEmpty)
        XCTAssertTrue(small.interfaces.isEmpty)
    }

    func testNewDisksAndInterfacesGetFreeNames() throws {
        var form = TalosVMForm.new(try options())
        form.addDisk(pool: "pool-b")
        form.addDisk(pool: "pool-b")
        XCTAssertEqual(form.disks.map(\.name), ["root", "disk1", "disk2"])
        form.addInterface(link: TalosVMLinkOption(name: "eth0", kind: "physical"))
        XCTAssertEqual(form.interfaces.map(\.name), ["eth0", "eth1"])
        XCTAssertEqual(form.interfaces.last?.attachment, "macvtap")
    }

    func testAnIncompleteDiskOrInterfaceBlocksTheReview() throws {
        var base = TalosVMForm.new(try options())
        base.name = "vm2"
        var form = base
        form.disks = [TalosVMFormDisk(name: "d", pool: "")]
        XCTAssertFalse(form.isComplete)
        form.disks = [TalosVMFormDisk(name: "d", pool: "pool-a", blank: true)]
        XCTAssertFalse(form.isComplete)
        form.disks[0].source = "images/installer.iso"
        XCTAssertTrue(form.isComplete)
        XCTAssertTrue(form.disks[0].isCdrom)
        XCTAssertFalse(form.disks[0].blank)
        form = base
        form.interfaces = [TalosVMFormInterface(name: "eth0")]
        XCTAssertFalse(form.isComplete)
    }

    func testTheFormIsSentInGoShape() throws {
        var form = TalosVMForm.new(try options())
        form.name = "vm2"
        let json = try TalosJSON.encode(form)
        let back = try TalosJSON.decode(TalosVMForm.self, from: json)
        XCTAssertEqual(back, form)
        let object = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any])
        XCTAssertEqual(
            Set(object.keys),
            ["name", "cpus", "memoryMiB", "profile", "powerState", "disks", "interfaces", "serialConsole"])
    }

    func testProblemsGoUnderTheirField() {
        let cases: [(String, TalosVMFormField)] = [
            ("this node declares no storage pool (StoragePoolConfig) for the virtual machine's disks", .general),
            (#"no StoragePoolConfig document declares storage pool "nope""#, .disks),
            ("disk root: a disk cannot shrink (from 30 GiB to 10 GiB): Talos ignores it", .disks),
            (#"duplicate disk name "d""#, .disks),
            (#"interface eth0: attachment "tap": choose bridge or macvtap"#, .interfaces),
            ("16 CPUs is more than the node has (8)", .cpus),
            ("give the virtual machine at least one CPU", .cpus),
            ("32768 MiB of memory is more than the node has (16 GiB)", .memory),
            (#"profile "fast": the node knows no such hardware profile"#, .profile),
            (#"power state "paused": choose running or stopped"#, .power),
            (#"name "Bad_Name": name can only contain ASCII letters, digits and hyphens"#, .name),
            ("networking.interfaces[0]: link is required", .interfaces),
            (#"disks[0]: no StoragePoolConfig document declares storage pool "nope""#, .disks),
            ("something else", .general),
        ]
        for (problem, field) in cases {
            XCTAssertEqual(TalosVMFormField(problem: problem), field, problem)
        }
        let grouped = TalosVMFormField.grouped(cases.map(\.0))
        XCTAssertEqual(grouped[.disks]?.count, 4)
        XCTAssertEqual(grouped[.general]?.count, 2)
    }
}
