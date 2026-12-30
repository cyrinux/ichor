import Foundation
import XCTest

@testable import IchorCore

final class CloudOVHTests: XCTestCase {
    private func options() throws -> OVHOptions {
        let json = """
            {"project":"scratch","currency":"EUR","regions":["DE1","GRA11"],
             "flavors":[{"id":"a","name":"b3-8","region":"GRA11","vcpus":2,"ramGB":8,"diskGB":50,"hourly":"0.0512"},
                        {"id":"b","name":"b3-8","region":"DE1","vcpus":2,"ramGB":8,"diskGB":50,"hourly":""}],
             "images":[{"id":"t","name":"Talos","region":"GRA11","private":true,"talos":true},
                       {"id":"d","name":"Debian","region":"DE1","private":false,"talos":false}]}
            """
        return try JSONDecoder().decode(OVHOptions.self, from: Data(json.utf8))
    }

    func testARegionListsOnlyItsOwn() throws {
        let value = try options()
        XCTAssertEqual(value.flavors(in: "GRA11").map(\.id), ["a"])
        XCTAssertEqual(value.images(in: "GRA11").map(\.id), ["t"])
        XCTAssertFalse(value.images(in: "DE1").contains(where: \.talos))
        XCTAssertTrue(value.flavors(in: "elsewhere").isEmpty)
    }

    func testAFlavorWithoutACatalogHasNoPrice() throws {
        XCTAssertEqual(try options().flavors(in: "DE1").first?.hourly, "")
    }

    func testNullListsDecodeEmpty() throws {
        let json = #"{"regions":null,"flavors":null,"images":null}"#
        let value = try JSONDecoder().decode(OVHOptions.self, from: Data(json.utf8))
        XCTAssertTrue(value.regions.isEmpty && value.flavors.isEmpty && value.images.isEmpty)
    }

    func testARunWithAnInstanceHasTheCloudTimeline() {
        let spec = OVHCreateSpec(region: "GRA11", flavorId: "a", imageId: "t", hostname: "node-c")
        let plain = JoinRequest(
            address: "", template: "", role: "", hostname: "node-c", disk: "", staticAddress: "", ovh: spec)
        XCTAssertEqual(plain.phases, JoinPhase.cloudRun)
        let omni = JoinRequest(
            address: "", template: "", role: "", hostname: "node-c", disk: "", staticAddress: "", ovh: spec, omni: true)
        XCTAssertEqual(omni.phases, JoinPhase.cloudOmniRun)
    }

    func testTheImageRowGoesFirstWhereNoTalosImageIsListed() throws {
        let value = try options()
        XCTAssertTrue(value.needsTalosImage(in: "DE1"))
        XCTAssertFalse(value.needsTalosImage(in: "GRA11"))
        XCTAssertTrue(value.needsTalosImage(in: "elsewhere"))
    }

    func testTheImageSpecUsesTheCoresNames() throws {
        let spec = OVHImageSpec(templateNode: "10.0.0.2", region: "GRA11")
        let object = try XCTUnwrap(
            JSONSerialization.jsonObject(with: JSONEncoder().encode(spec)) as? [String: Any])
        XCTAssertEqual(object["templateNode"] as? String, "10.0.0.2")
        XCTAssertEqual(object["region"] as? String, "GRA11")
        XCTAssertEqual(object["flavorId"] as? String, "")
        XCTAssertEqual(object["name"] as? String, "")
    }

    func testTheImageCostAndResultDecode() throws {
        let costJSON = #"{"flavor":"d2-2","hourly":"0.0099","currency":"EUR","region":"GRA11"}"#
        let cost = try JSONDecoder().decode(OVHImageCost.self, from: Data(costJSON.utf8))
        XCTAssertEqual(cost.hourlyPrice, "0.0099 EUR")
        let unpriced = try JSONDecoder().decode(OVHImageCost.self, from: Data(#"{"flavor":"d2-2"}"#.utf8))
        XCTAssertNil(unpriced.hourlyPrice)
        let json = #"""
            {"imageId":"snap-1","name":"talos-v1.12.0-0123456789ab","region":"GRA11","sizeGB":2.5,
             "created":"2026-01-02T03:04:05Z"}
            """#
        let result = try JSONDecoder().decode(OVHImageResult.self, from: Data(json.utf8))
        XCTAssertEqual(result.made, MadeImage(id: "snap-1", name: "talos-v1.12.0-0123456789ab"))
        XCTAssertEqual(result.sizeGB, 2.5)
    }

    func testAnImageRunHasTheRescueSteps() {
        let spec = OVHImageSpec(region: "GRA11")
        let request = JoinRequest(
            address: "", template: "", role: "", hostname: "Talos GRA11", disk: "", staticAddress: "", ovhImage: spec)
        XCTAssertEqual(request.imageKind, .ovhImage)
        XCTAssertEqual(request.phases, [.creating, .rescue, .writing, .snapshot, .cleanup, .done])
        XCTAssertTrue(request.imageRun)
        XCTAssertFalse(request.cloud)
        XCTAssertEqual(request.withReplacing(true).ovhImage, spec)
    }
}
