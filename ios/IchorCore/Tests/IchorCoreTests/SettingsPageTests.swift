import XCTest
@testable import IchorCore

final class SettingsPageTests: XCTestCase {
    func testPagesKeepTheSettingsOrder() {
        XCTAssertEqual(
            SettingsPage.allCases.map(\.rawValue),
            [
                "appearance", "security", "privacy", "alerts", "ai", "gitHosts", "plugins", "kubernetes", "clusters",
                "support", "about",
            ]
        )
    }

    func testKubernetesIsAPageOfItsOwn() {
        XCTAssertEqual(SettingsPage.allCases.count, 11)
        XCTAssertTrue(SettingsPage.allCases.contains(.kubernetes))
    }

    func testEveryPageHasItsOwnIcon() {
        XCTAssertEqual(Set(SettingsPage.allCases.map(\.systemImage)).count, SettingsPage.allCases.count)
    }
}
