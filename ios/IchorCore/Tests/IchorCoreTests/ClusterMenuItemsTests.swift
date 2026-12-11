import XCTest
@testable import IchorCore

final class ClusterMenuItemsTests: XCTestCase {
    private let share: [ClusterMenuItem] = [.incidentSummary, .shareLink]

    func testTalosAdminGetsEveryGroupInOrder() {
        let admin = ContextSummary(name: "admin@lab", roles: ["os:admin"])
        XCTAssertEqual(
            clusterMenuGroups(context: admin, canSwitch: true),
            [
                [.switchCluster, .fleet, .manage],
                [.upgradeCluster, .upgradeKubernetes, .addNode, .rotateCA, .updates, .runbooks],
                [.renewCertificate, .issueConfig],
                share,
            ])
    }

    func testTalosReaderCannotUpgradeNorIssue() {
        let reader = ContextSummary(name: "reader@lab", roles: ["os:reader"])
        let groups = clusterMenuGroups(context: reader, canSwitch: true)
        XCTAssertEqual(groups[1], [.addNode, .updates, .runbooks])
        XCTAssertEqual(groups[2], share)
    }

    func testTalosOperatorHasNoCredentialEntries() {
        let operatorContext = ContextSummary(name: "operator@lab", roles: ["os:operator"])
        let groups = clusterMenuGroups(context: operatorContext, canSwitch: false)
        XCTAssertEqual(groups.count, 3)
        XCTAssertFalse(groups.joined().contains { [.rotateCA, .renewCertificate, .issueConfig].contains($0) })
    }

    func testOmniUpgradesAndAddsANode() {
        let omni = ContextSummary(name: "omni-lab", omni: true)
        XCTAssertEqual(
            clusterMenuGroups(context: omni, canSwitch: false),
            [
                [.manage],
                [.upgradeCluster, .upgradeKubernetes, .addNode, .updates, .runbooks],
                share,
            ])
    }

    func testKubeconfigClusterOperatesWithRunbooksOnly() {
        let kube = ContextSummary(name: "kind-dev", kind: ContextKind.kube)
        XCTAssertEqual(
            clusterMenuGroups(context: kube, canSwitch: true),
            [[.switchCluster, .fleet, .manage], [.updates, .runbooks], share])
    }

    func testNoActiveClusterHasNoIncidentSummary() {
        XCTAssertEqual(clusterMenuGroups(context: nil, canSwitch: false), [[.manage], [.runbooks], [.shareLink]])
    }
}
