import XCTest
@testable import IchorCore

final class PodActionRunTests: XCTestCase {
    private func item(
        _ id: PodActionID, group: String = "observe", enabled: Bool = true, why: String = "",
        target: PodActionTarget? = nil
    ) -> PodActionItem {
        PodActionItem(id: id, group: group, enabled: enabled, why: why, target: target)
    }

    func testEveryActionHasASymbol() {
        for id in PodActionID.allCases {
            XCTAssertFalse(id.symbol.isEmpty, "\(id) has no symbol")
        }
        XCTAssertEqual(
            Set(PodActionID.allCases.map(\.symbol)).count, PodActionID.allCases.count, "symbols are distinct")
    }

    func testEachActionDoesOneThing() {
        let owner = PodActionTarget(kind: "Deployment", namespace: "web", name: "api")
        let node = PodActionTarget(kind: "Node", name: "worker-1")
        let expected: [PodActionID: PodActionEffect?] = [
            .logs: .sheet(.logs),
            .previousLogs: .sheet(.previousLogs),
            .events: .sheet(.events),
            .explain: .sheet(.explain),
            .logSearch: .sheet(.logSearch),
            .liveFlows: .sheet(.liveFlows),
            .shell: .sheet(.shell),
            .portForward: .sheet(.portForward),
            .yaml: .sheet(.yaml),
            .openOwner: .sheet(.owner(kind: "Deployment", namespace: "web", name: "api")),
            .openNode: .sheet(.node(name: "worker-1")),
            .pin: .pin,
            .share: .share,
            .copyName: .copyName,
            .addToHome: nil,
            .delete: .confirmDelete,
        ]
        XCTAssertEqual(Set(expected.keys), Set(PodActionID.allCases), "every action is covered")
        for id in PodActionID.allCases {
            let target = id == .openOwner ? owner : id == .openNode ? node : nil
            XCTAssertEqual(item(id, target: target).effect, expected[id] ?? nil, "\(id)")
        }
    }

    func testADisabledActionDoesNothing() {
        for id in PodActionID.allCases {
            XCTAssertNil(item(id, enabled: false).effect, "\(id)")
        }
    }

    func testANavigationWithoutItsTargetDoesNothing() {
        XCTAssertNil(item(.openOwner).effect)
        XCTAssertNil(item(.openNode, target: PodActionTarget(kind: "Node", name: "")).effect)
    }

    func testOnlyTheLogsAreTheSheetRoot() {
        XCTAssertTrue(PodSheetPage.logs.isRoot)
        XCTAssertTrue(PodSheetPage.previousLogs.isRoot)
        XCTAssertFalse(PodSheetPage.events.isRoot)
        XCTAssertFalse(PodSheetPage.node(name: "worker-1").isRoot)
    }

    func testTerminatingIsNotARefusal() {
        XCTAssertTrue(item(.delete, group: "danger", enabled: false, why: podWhyTerminating).terminating)
        XCTAssertFalse(item(.delete, group: "danger", enabled: false).terminating)
        XCTAssertFalse(item(.delete, group: "danger", why: podWhyTerminating).terminating)
    }

    func testGroupsFollowTheCoreOrder() {
        let actions = [
            item(.logs), item(.events),
            item(.shell, group: "act"), item(.yaml, group: "act"),
            item(.openNode, group: "navigate"),
            item(.pin, group: "share"), item(.addToHome, group: "share"),
            item(.delete, group: "danger"),
        ]
        XCTAssertEqual(
            podActionGroups(actions).map { $0.map(\.id) },
            [[.logs, .events], [.shell, .yaml], [.openNode], [.pin], [.delete]])
        XCTAssertEqual(podActionGroups([]).count, 0)
    }

    func testTheContractFixtureRuns() throws {
        let list = try TalosJSON.decode(
            PodActionList.self,
            from: """
                {"namespace":"demo","name":"worker-1","found":true,"actions":[
                  {"id":"openOwner","group":"navigate","enabled":true,
                   "target":{"kind":"Deployment","namespace":"demo","name":"worker"}},
                  {"id":"delete","group":"danger","enabled":false,"destructive":true,"why":"terminating"}
                ]}
                """)
        XCTAssertEqual(
            list.action(.openOwner)?.effect, .sheet(.owner(kind: "Deployment", namespace: "demo", name: "worker")))
        XCTAssertEqual(list.action(.delete)?.terminating, true)
        XCTAssertNil(list.action(.delete)?.effect)
    }

    func testAPodNamedElsewhereIsReadByTheCore() {
        let named = KubePod(namespace: "web", name: "api-7d9f-x2k")
        XCTAssertTrue(named.isNameOnly)
        XCTAssertNil(named.catalogueInput)
        let listed = KubePod(namespace: "web", name: "api-7d9f-x2k", status: "Running", node: "worker-1", created: 1)
        XCTAssertFalse(listed.isNameOnly)
        XCTAssertEqual(listed.catalogueInput?.id, listed.id)
    }

    func testAGonePodIsSaid() throws {
        let gone = try TalosJSON.decode(
            PodActionList.self,
            from: """
                {"namespace":"demo","name":"worker-1","found":false,"actions":[
                  {"id":"events","group":"observe","enabled":true}
                ]}
                """)
        XCTAssertTrue(gone.isGone)
        XCTAssertNil(gone.pod)
        XCTAssertEqual(gone.action(.events)?.effect, .sheet(.events))
        XCTAssertFalse(PodActionList(namespace: "demo", name: "worker-1").isGone)
    }
}
