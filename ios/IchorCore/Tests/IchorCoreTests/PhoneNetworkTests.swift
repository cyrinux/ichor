import XCTest
@testable import IchorCore

final class PhoneNetworkTests: XCTestCase {
    /// Every combination of the three inputs.
    func testEveryCombination() {
        let cases: [(satisfied: Bool, hasCarrier: Bool, vpnUp: Bool, expected: PhoneNetwork)] = [
            (true, true, true, .online),
            (true, true, false, .online),
            (true, false, true, .vpnDown),
            (true, false, false, .offline),
            (false, true, true, .offline),
            (false, true, false, .offline),
            (false, false, true, .vpnDown),
            (false, false, false, .offline),
        ]
        for item in cases {
            XCTAssertEqual(
                phoneNetwork(satisfied: item.satisfied, hasCarrier: item.hasCarrier, vpnUp: item.vpnUp),
                item.expected,
                "satisfied \(item.satisfied), carrier \(item.hasCarrier), VPN \(item.vpnUp)")
        }
    }

    func testAirplaneModeWithAVpnIsVpnDown() {
        XCTAssertEqual(phoneNetwork(satisfied: true, hasCarrier: false, vpnUp: true), .vpnDown)
    }

    func testAVpnOverWifiIsOnline() {
        XCTAssertEqual(phoneNetwork(satisfied: true, hasCarrier: true, vpnUp: true), .online)
    }
}
