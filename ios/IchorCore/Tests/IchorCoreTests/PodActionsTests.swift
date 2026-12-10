import XCTest
@testable import IchorCore

final class PodActionsTests: XCTestCase {
    func testIDsFollowTheCoreCatalogue() {
        XCTAssertEqual(
            PodActionID.allCases.map(\.rawValue),
            [
                "logs", "previousLogs", "events", "explain", "logSearch", "liveFlows",
                "shell", "portForward", "yaml", "openOwner", "openNode",
                "pin", "share", "copyName", "addToHome", "delete",
            ])
    }

    func testAnIDFromANewerCoreIsDropped() throws {
        let list = try TalosJSON.decode(
            PodActionList.self,
            from: """
                {"namespace":"web","name":"api-1","found":true,"actions":[
                  {"id":"logs","group":"observe","enabled":true},
                  {"id":"evict","group":"act","enabled":true},
                  {"id":"delete","group":"danger","enabled":false,"destructive":true,
                   "denied":{"allowed":false,"verb":"delete","resource":"pods","namespace":"web","reason":"RBAC: no rule"}}
                ]}
                """)
        XCTAssertEqual(list.actions.map(\.id), [.logs, .delete])
        let delete = try XCTUnwrap(list.action(.delete))
        XCTAssertFalse(delete.enabled)
        XCTAssertTrue(delete.destructive)
        XCTAssertEqual(delete.denied?.deniedResource, "pods")
        XCTAssertEqual(delete.denied?.isDenied, true)
        XCTAssertNil(list.action(.shell))
    }

    func testAGonePodHasNoPod() throws {
        let list = try TalosJSON.decode(
            PodActionList.self,
            from: #"{"namespace":"web","name":"api-1","found":false,"actions":[{"id":"events","group":"observe"}]}"#)
        XCTAssertFalse(list.found)
        XCTAssertNil(list.pod)
        XCTAssertEqual(list.actions.map(\.id), [.events])
        XCTAssertTrue(list.actions[0].enabled, "a missing enabled offers the action")
    }

    func testTheClientIsWrittenInFull() throws {
        let decoded = try JSONSerialization.jsonObject(with: Data(PodActionsClient.ios.json.utf8)) as? [String: Any]
        XCTAssertEqual(decoded?["platform"] as? String, "ios")
        XCTAssertEqual(decoded?["ai"] as? Bool, false)
        XCTAssertEqual(decoded?["logsBackend"] as? Bool, false)
    }
}
