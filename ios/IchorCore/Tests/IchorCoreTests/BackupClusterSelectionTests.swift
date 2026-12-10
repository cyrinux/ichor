import XCTest
@testable import IchorCore

final class BackupClusterSelectionTests: XCTestCase {
    private let choices = [
        BackupClusterChoice(name: "alpha", label: "Alpha"),
        BackupClusterChoice(name: "beta", label: "Beta"),
        BackupClusterChoice(name: "gamma", label: "Gamma"),
    ]

    func testEveryClusterTickedIsTheFullBackup() {
        XCTAssertNil(backupSelection(of: choices, selected: ["alpha", "beta", "gamma"]))
    }

    func testSomeClustersAreTheNamesTicked() {
        XCTAssertEqual(backupSelection(of: choices, selected: ["beta"]), ["beta"])
        XCTAssertEqual(backupSelection(of: choices, selected: []), [])
    }

    func testAllToggleTicksThenClears() {
        XCTAssertEqual(backupToggledAll(choices, selected: ["alpha"]), ["alpha", "beta", "gamma"])
        XCTAssertEqual(backupToggledAll(choices, selected: ["alpha", "beta", "gamma"]), [])
    }

    func testContextsKeptInTheirOrder() {
        let contexts = [
            ContextSummary(name: "gamma", fingerprint: "fp-g"),
            ContextSummary(name: "alpha", kind: ContextKind.kube, fingerprint: "fp-a"),
            ContextSummary(name: "beta", fingerprint: "fp-b"),
        ]
        XCTAssertEqual(backupContexts(contexts, keeping: nil).map(\.name), ["gamma", "alpha", "beta"])
        XCTAssertEqual(backupContexts(contexts, keeping: ["beta", "gamma"]).map(\.name), ["gamma", "beta"])
        XCTAssertEqual(backupContexts(contexts, keeping: ["alpha"]).map(\.fingerprint), ["fp-a"])
        XCTAssertTrue(backupContexts(contexts, keeping: []).isEmpty)
    }

    func testNamesJSONIsAListOfTheKeptNames() throws {
        let json = backupContextNamesJSON([ContextSummary(name: "a\"b"), ContextSummary(name: "c")])
        let names = try JSONDecoder().decode([String].self, from: Data(json.utf8))
        XCTAssertEqual(names, ["a\"b", "c"])
        XCTAssertEqual(backupContextNamesJSON([]), "[]")
    }
}
