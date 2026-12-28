import XCTest
@testable import IchorCore

final class GarageWorkersTests: XCTestCase {
    // Shaped like KubeGarageWorkers' answer (the demo node).
    private let node = #"""
        {"id":"1b7e44c9a2f03d58","error":"","futureField":1,"workers":[
          {"id":47,"name":"block_ref sync","table":"block_ref","kind":"sync","state":"busy","errors":240,"consecutiveErrors":239,
           "lastError":"Network error","lastErrorSecs":34,"tranquility":-1,"queue":1,"persistentErrors":-1,"progress":"","freeform":[]},
          {"id":26,"name":"object Merkle","table":"object","kind":"merkle","state":"busy","queue":281},
          {"id":9,"name":"Block scrub worker","kind":"scrub","state":"idle","tranquility":4,"queue":-1,"freeform":null},
          {"id":10,"name":"admin_token Merkle","table":"admin_token","kind":"merkle","state":"idle","queue":0}]}
        """#

    func testDecodesTheWorkers() throws {
        let n = try TalosJSON.decode(GarageWorkerNode.self, from: node)
        XCTAssertEqual(n.nodeID, "1b7e44c9a2f03d58")
        XCTAssertEqual(n.workers.map(\.id), [47, 26, 9, 10])
        let sync = n.workers[0]
        XCTAssertTrue(sync.failing)
        XCTAssertGreaterThanOrEqual(sync.consecutiveErrors, GarageWorker.stuckRuns)
        XCTAssertEqual(sync.lastError, "Network error")
        XCTAssertTrue(n.workers[1].active)
        XCTAssertEqual(n.workers[1].lastErrorSecs, -1)
        XCTAssertEqual(n.workers[2].freeform, [])
        XCTAssertTrue(n.workers[2].quiet, "an idle worker with only a tranquility folds away")
        XCTAssertTrue(n.workers[3].quiet)
    }

    func testQueueTrendKeepsTheLastReadsAndDropsGoneWorkers() throws {
        let n = try TalosJSON.decode(GarageWorkerNode.self, from: node)
        let start = Date(timeIntervalSince1970: 0)
        var queues: [Int64: [GarageQueueSample]] = [99: [GarageQueueSample(at: start, value: 5)]]
        for i in 0..<(GarageQueueTrend.samples + 5) {
            queues = GarageQueueTrend.sampled(queues, n, at: start.addingTimeInterval(Double(i) * 15))
        }
        XCTAssertNil(queues[99])
        XCTAssertNil(queues[9], "no queue, no samples")
        XCTAssertEqual(queues[26]?.count, GarageQueueTrend.samples)
        XCTAssertEqual(GarageQueueTrend.perMinute(queues[26] ?? []), 0)
    }

    func testPerMinute() {
        let t = Date(timeIntervalSince1970: 0)
        XCTAssertNil(GarageQueueTrend.perMinute([]))
        XCTAssertNil(GarageQueueTrend.perMinute([GarageQueueSample(at: t, value: 10)]))
        let draining = [
            GarageQueueSample(at: t, value: 1000),
            GarageQueueSample(at: t.addingTimeInterval(120), value: 400),
        ]
        XCTAssertEqual(GarageQueueTrend.perMinute(draining), -300)
    }
}
