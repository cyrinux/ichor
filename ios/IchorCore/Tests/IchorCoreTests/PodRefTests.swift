import XCTest
@testable import IchorCore

final class PodRefTests: XCTestCase {
    func testSplitsOnTheFirstSlash() {
        XCTAssertEqual(PodRef(path: "shop/cart-7d9f-x2k"), PodRef(namespace: "shop", name: "cart-7d9f-x2k"))
    }

    func testAValueWithoutASlashIsNoPod() {
        XCTAssertNil(PodRef(path: "cart-7d9f-x2k"))
        XCTAssertNil(PodRef(path: ""))
    }

    func testAnEmptySideIsNoPod() {
        XCTAssertNil(PodRef(path: "shop/"))
        XCTAssertNil(PodRef(path: "/cart-7d9f-x2k"))
        XCTAssertNil(PodRef(path: "/"))
    }

    func testANameWithAnotherSlashIsNoPod() {
        XCTAssertNil(PodRef(path: "shop/cart/extra"))
    }

    func testALogLineNamesItsPodWithItsNamespace() {
        let expected = PodRef(namespace: "shop", name: "cart-7d9f-x2k")
        XCTAssertEqual(PodRef(logLabels: ["pod": "cart-7d9f-x2k", "namespace": "shop"]), expected)
        XCTAssertEqual(
            PodRef(logLabels: ["kubernetes_pod_name": "cart-7d9f-x2k", "kubernetes_namespace_name": "shop"]), expected)
    }

    func testALogLineWithoutItsNamespaceNamesNoPod() {
        XCTAssertNil(PodRef(logLabels: ["pod": "cart-7d9f-x2k"]))
        XCTAssertNil(PodRef(logLabels: ["namespace": "shop"]))
        XCTAssertNil(PodRef(logLabels: ["pod": "", "namespace": "shop"]))
        XCTAssertNil(PodRef(logLabels: [:]))
    }
}
