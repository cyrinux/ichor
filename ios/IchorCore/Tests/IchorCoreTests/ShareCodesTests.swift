import XCTest
@testable import IchorCore

final class ShareCodesTests: XCTestCase {
    func testDecodesOneCode() throws {
        let codes = try ShareCodes(json: #"["ichor-config:abc"]"#)
        XCTAssertEqual(codes.codes, ["ichor-config:abc"])
        XCTAssertFalse(codes.isSet)
        XCTAssertEqual(codes.next(after: 0), 0)
        XCTAssertEqual(codes.previous(before: 0), 0)
    }

    func testPartsCycleBothWays() throws {
        let codes = try ShareCodes(json: #"["ichor:1/3:a","ichor:2/3:b","ichor:3/3:c"]"#)
        XCTAssertTrue(codes.isSet)
        XCTAssertEqual(codes.next(after: 0), 1)
        XCTAssertEqual(codes.next(after: 2), 0)
        XCTAssertEqual(codes.previous(before: 0), 2)
        XCTAssertEqual(codes.previous(before: 2), 1)
    }

    func testDescriptionNeverPrintsTheCodes() throws {
        let codes = try ShareCodes(json: #"["ichor-config:secret-key"]"#)
        XCTAssertEqual(codes.description, "ShareCodes(1)")
        XCTAssertFalse("\(codes)".contains("secret"))
    }

    func testRejectsWhatIsNotAnArrayOfStrings() {
        XCTAssertThrowsError(try ShareCodes(json: #"{"codes":1}"#))
        XCTAssertThrowsError(try ShareCodes(json: ""))
    }

    func testEmptyArrayStaysOnTheFirstIndex() throws {
        let codes = try ShareCodes(json: "[]")
        XCTAssertEqual(codes.next(after: 0), 0)
        XCTAssertEqual(codes.previous(before: 0), 0)
    }
}
