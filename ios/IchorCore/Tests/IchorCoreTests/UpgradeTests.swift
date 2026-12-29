import XCTest
@testable import IchorCore

final class UpgradeTests: XCTestCase {
    func testPlanDecoding() throws {
        let plan = try TalosJSON.decode(
            UpgradePlan.self,
            from: """
                {"node":"192.0.2.10","hostname":"cp-1","controlPlane":true,"currentVersion":"v1.11.2",
                 "currentImage":"factory.talos.dev/installer/abc:v1.11.2","schematic":"abc",
                 "etcd":{"members":3,"healthy":2,"thisNodeMember":true,"quorumAfterLoss":false},
                 "blockers":["etcd would lose quorum"],"warnings":null,"forceable":true}
                """)
        XCTAssertEqual(plan.forceable, true)
        XCTAssertEqual(plan.hostname, "cp-1")
        XCTAssertTrue(plan.controlPlane)
        XCTAssertEqual(
            plan.etcd, UpgradePlan.Etcd(members: 3, healthy: 2, thisNodeMember: true, quorumAfterLoss: false))
        XCTAssertEqual(plan.blockers, ["etcd would lose quorum"])
        XCTAssertEqual(plan.warnings, [])

        let worker = try TalosJSON.decode(UpgradePlan.self, from: #"{"node":"w","etcd":null}"#)
        XCTAssertNil(worker.etcd)
        XCTAssertFalse(worker.controlPlane)
        XCTAssertEqual(worker.acknowledge, [])
        XCTAssertEqual(plan.acknowledge, [])

        let single = try TalosJSON.decode(
            UpgradePlan.self, from: #"{"node":"n","acknowledge":["single control plane"]}"#)
        XCTAssertEqual(single.acknowledge, ["single control plane"])
        let nullAck = try TalosJSON.decode(UpgradePlan.self, from: #"{"node":"n","acknowledge":null}"#)
        XCTAssertEqual(nullAck.acknowledge, [])
    }

    func testReleasesDecoding() throws {
        let releases = try TalosJSON.decode(
            [TalosRelease].self,
            from: """
                [{"version":"v1.12.0-beta.1","date":"2026-09-20","prerelease":true},{"version":"v1.11.3"}]
                """)
        XCTAssertEqual(
            releases,
            [
                TalosRelease(version: "v1.12.0-beta.1", date: "2026-09-20", prerelease: true),
                TalosRelease(version: "v1.11.3"),
            ])
        XCTAssertEqual(
            upgradeSuggestions(
                releases + [TalosRelease(version: "v1.11.2")], current: "1.11.2", includePrerelease: false
            )
            .map(\.version), ["v1.11.3"])
        XCTAssertEqual(upgradeSuggestions(releases, current: "v1.11.2", includePrerelease: true).count, 2)
    }

    func testVersions() {
        XCTAssertEqual(normalizedTalosVersion(" 1.11.3 "), "v1.11.3")
        XCTAssertEqual(normalizedTalosVersion("V1.12.0-alpha.2"), "v1.12.0-alpha.2")
        XCTAssertNil(normalizedTalosVersion("1.11"))
        XCTAssertNil(normalizedTalosVersion("latest"))
        XCTAssertNil(normalizedTalosVersion(""))
        XCTAssertTrue(isTalosDowngrade(from: "v1.11.2", to: "v1.10.9"))
        XCTAssertFalse(isTalosDowngrade(from: "v1.11.2", to: "v1.11.2"))
        XCTAssertFalse(isTalosDowngrade(from: "v1.9.9", to: "v1.10.0"))
        XCTAssertFalse(isTalosDowngrade(from: "", to: "v1.10.0"))
    }

    func testGate() {
        let clean = UpgradePlan(node: "n", currentVersion: "v1.11.2")
        XCTAssertTrue(UpgradeGate(plan: clean, targetVersion: "v1.11.3", force: false, busy: false).canStart)
        XCTAssertFalse(UpgradeGate(plan: clean, targetVersion: "v1.11.3", force: false, busy: true).canStart)
        let invalid = UpgradeGate(plan: clean, targetVersion: "next", force: false, busy: false)
        XCTAssertFalse(invalid.canStart)
        XCTAssertTrue(invalid.invalidVersion)
        XCTAssertTrue(UpgradeGate(plan: clean, targetVersion: "1.10.0", force: false, busy: false).downgrade)
        XCTAssertTrue(UpgradeGate(plan: clean, targetVersion: "1.11.2", force: false, busy: false).sameVersion)
        XCTAssertFalse(UpgradeGate(plan: clean, targetVersion: "v1.11.3", force: false, busy: false).forceAvailable)

        let etcd = UpgradePlan(
            node: "n", controlPlane: true, currentVersion: "v1.11.2",
            blockers: ["etcd is unhealthy", "Losing this member breaks quorum"])
        let blocked = UpgradeGate(plan: etcd, targetVersion: "v1.11.3", force: false, busy: false)
        XCTAssertFalse(blocked.canStart)
        XCTAssertTrue(blocked.forceAvailable)
        XCTAssertTrue(UpgradeGate(plan: etcd, targetVersion: "v1.11.3", force: true, busy: false).canStart)

        let other = UpgradePlan(node: "n", blockers: ["etcd is unhealthy", "node is not reachable"])
        let hard = UpgradeGate(plan: other, targetVersion: "v1.11.3", force: true, busy: false)
        XCTAssertFalse(hard.forceAvailable)
        XCTAssertFalse(hard.canStart)

        // Go's verdict wins over the texts.
        let goSays = UpgradePlan(node: "n", blockers: ["member cp-2 is down"], forceable: true)
        XCTAssertTrue(UpgradeGate(plan: goSays, targetVersion: "v1.11.3", force: true, busy: false).canStart)
        let goRefuses = UpgradePlan(node: "n", blockers: ["etcd is unhealthy"], forceable: false)
        XCTAssertFalse(UpgradeGate(plan: goRefuses, targetVersion: "v1.11.3", force: true, busy: false).forceAvailable)
    }

    func testGateAcknowledgments() {
        let clean = UpgradePlan(node: "n", currentVersion: "v1.11.2")
        let none = UpgradeGate(plan: clean, targetVersion: "v1.11.3", force: false, busy: false)
        XCTAssertEqual(none.acknowledgments, [])
        XCTAssertTrue(none.canRequest)
        XCTAssertTrue(none.canStart)

        let single = UpgradePlan(
            node: "n", controlPlane: true, currentVersion: "v1.11.2", acknowledge: ["single control plane"])
        let unconfirmed = UpgradeGate(plan: single, targetVersion: "v1.11.3", force: false, busy: false)
        XCTAssertEqual(unconfirmed.acknowledgments, ["single control plane"])
        XCTAssertTrue(unconfirmed.canRequest)
        XCTAssertFalse(unconfirmed.canStart)
        XCTAssertTrue(
            UpgradeGate(plan: single, targetVersion: "v1.11.3", force: false, busy: false, acknowledged: true).canStart)

        // The version risk is one more, after the plan's; blank is none.
        let risky = UpgradeGate(
            plan: single, targetVersion: "v1.13.0", versionRisk: "skips minor versions", force: false, busy: false)
        XCTAssertEqual(risky.acknowledgments, ["single control plane", "skips minor versions"])
        XCTAssertEqual(
            UpgradeGate(plan: clean, targetVersion: "v1.11.3", versionRisk: " ", force: false, busy: false)
                .acknowledgments, [])
        XCTAssertFalse(
            UpgradeGate(
                plan: clean, targetVersion: "v1.13.0", versionRisk: "skips minor versions", force: false, busy: false
            ).canStart)

        // Force skips etcd blockers, never the acknowledgments.
        let blocked = UpgradePlan(
            node: "n", blockers: ["etcd is unhealthy"], acknowledge: ["only endpoint"], forceable: true)
        let forced = UpgradeGate(plan: blocked, targetVersion: "v1.11.3", force: true, busy: false)
        XCTAssertTrue(forced.canRequest)
        XCTAssertFalse(forced.canStart)
        XCTAssertTrue(
            UpgradeGate(plan: blocked, targetVersion: "v1.11.3", force: true, busy: false, acknowledged: true).canStart)
        // Acknowledging does not lift blockers.
        XCTAssertFalse(
            UpgradeGate(plan: blocked, targetVersion: "v1.11.3", force: false, busy: false, acknowledged: true).canStart
        )
    }

    func testPhaseNamesAndOrder() {
        XCTAssertEqual(UpgradePhase.allCases.filter(\.needsApp), [.requested, .installing])
        XCTAssertEqual(UpgradePhase.allCases, [.requested, .installing, .rebooting, .waiting, .booted, .done])
        XCTAssertTrue(UpgradePhase.requested < .installing)
        XCTAssertTrue(UpgradePhase.booted < .done)
        XCTAssertEqual(UpgradePhase(go: "waiting for node"), .waiting)
        XCTAssertEqual(UpgradePhase(go: "waiting_for_node"), .waiting)
        XCTAssertEqual(UpgradePhase(go: "WaitingForNode"), .waiting)
        XCTAssertEqual(UpgradePhase(go: "Rebooting"), .rebooting)
        XCTAssertNil(UpgradePhase(go: "mystery"))
    }

    func testProgressDecoding() throws {
        let ms = try TalosJSON.decode(
            UpgradeProgress.self, from: #"{"phase":"installing","message":"pulling","at":1800000000000}"#)
        XCTAssertEqual(ms, UpgradeProgress(phase: "installing", message: "pulling", at: 1_800_000_000_000))
        let iso = try TalosJSON.decode(UpgradeProgress.self, from: #"{"phase":"done","at":"2027-01-15T08:00:00Z"}"#)
        XCTAssertEqual(iso.at, 1_800_000_000_000)
    }

    func testTimeline() {
        let events = [
            UpgradeProgress(phase: "requested", message: "sent", at: 1),
            UpgradeProgress(phase: "installing", message: "pulling image", at: 2),
            UpgradeProgress(phase: "installing", message: "installed", at: 3),
            UpgradeProgress(phase: "requested", message: "late", at: 4),
            UpgradeProgress(phase: "mystery", message: "still installing", at: 5),
        ]
        let steps = upgradeTimeline(events)
        XCTAssertEqual(steps.map(\.state), [.done, .current, .pending, .pending, .pending, .pending])
        XCTAssertEqual(steps[0].message, "late")
        XCTAssertEqual(steps[1].at, 2)
        XCTAssertEqual(steps[1].message, "still installing")

        let finished = upgradeTimeline(events + [UpgradeProgress(phase: "booted", at: 9)], finished: true)
        XCTAssertEqual(finished.map(\.state), Array(repeating: .done, count: 6))

        let failed = upgradeTimeline(events + [UpgradeProgress(phase: "rebooting", at: 6)], failure: "timed out")
        XCTAssertEqual(failed.map(\.state), [.done, .done, .failed, .pending, .pending, .pending])
        XCTAssertEqual(failed[2].message, "timed out")

        let early = upgradeTimeline([], failure: "permission denied")
        XCTAssertEqual(early.first?.state, .failed)
        XCTAssertEqual(upgradeTimeline([]).map(\.state), Array(repeating: .pending, count: 6))
    }

    private let tenReleases = (0...9).reversed().map { "v1.12.\($0)" }

    func testOfferedVersionsKeepTheSelectedSeventh() {
        let offered = offeredVersions(tenReleases, selected: "v1.12.3", showAll: false)
        XCTAssertEqual(offered.versions, ["v1.12.9", "v1.12.8", "v1.12.7", "v1.12.6", "v1.12.5", "v1.12.4", "v1.12.3"])
        XCTAssertEqual(offered.hidden, 3)
        XCTAssertFalse(offered.selectedUnlisted)
    }

    func testOfferedVersionsShowAllAndFlagAnUnlistedChoice() {
        let all = offeredVersions(tenReleases, selected: "v1.12.3", showAll: true)
        XCTAssertEqual(all.versions, tenReleases)
        XCTAssertEqual(all.hidden, 0)

        let unlisted = offeredVersions(tenReleases, selected: "v1.11.0", showAll: false)
        XCTAssertEqual(unlisted.versions, Array(tenReleases.prefix(6)) + ["v1.11.0"])
        XCTAssertEqual(unlisted.hidden, 4)
        XCTAssertTrue(unlisted.selectedUnlisted)

        let nothingChosen = offeredVersions(tenReleases, selected: "", showAll: false)
        XCTAssertEqual(nothingChosen.versions, Array(tenReleases.prefix(6)))
        XCTAssertFalse(nothingChosen.selectedUnlisted)
    }

    func testOfferedVersionsWithoutAListKeepTheChoice() {
        let offline = offeredVersions([], selected: "v1.12.3", showAll: false)
        XCTAssertEqual(offline.versions, ["v1.12.3"])
        XCTAssertEqual(offline.hidden, 0)
        XCTAssertTrue(offline.selectedUnlisted)

        let doubled = offeredVersions(["v1.12.1", "", "v1.12.1", "v1.12.0"], selected: "v1.12.0", showAll: false)
        XCTAssertEqual(doubled.versions, ["v1.12.1", "v1.12.0"])
    }

    func testHeimdallReleasesOrderByTheirNumber() {
        XCTAssertTrue(isOutdatedTalos("v1.15.0-heimdall.9", latest: "v1.15.0-heimdall.10"))
        XCTAssertTrue(isOutdatedTalos("v1.15.0-heimdall.3", latest: "v1.15.0-heimdall.4"))
        XCTAssertFalse(isOutdatedTalos("v1.15.0-heimdall.10", latest: "v1.15.0-heimdall.9"))
        XCTAssertFalse(isOutdatedTalos("v1.15.0-heimdall.2", latest: "v1.15.0-heimdall.2"))
        XCTAssertTrue(isOutdatedTalos("v1.15.0-beta.1", latest: "v1.15.0-beta.2"))
        XCTAssertTrue(isOutdatedTalos("v1.15.0-beta.9", latest: "v1.15.0-rc.0"))
        XCTAssertFalse(isOutdatedTalos("v1.15.0", latest: "v1.15.0-heimdall.1"))
        XCTAssertTrue(isOutdatedTalos("v1.13.4", latest: "v1.14.2"))
        XCTAssertNil(compareTalosVersions("garbage", "v1.14.2"))
    }

    func testUpdateInfoNamesTheOS() throws {
        let info = try TalosJSON.decode(
            TalosUpdateInfo.self,
            from: #"{"latest":"v1.15.0-heimdall.3","newer":true,"outdated":1,"os":"HeimdallOS"}"#)
        XCTAssertEqual(info.os, "HeimdallOS")
        XCTAssertEqual(try TalosJSON.decode(TalosUpdateInfo.self, from: #"{"latest":"v1.14.2"}"#).os, "Talos")
        XCTAssertEqual(talosOSName("v1.15.0-heimdall.2"), "HeimdallOS")
        XCTAssertEqual(talosOSName("v1.15.0-alpha.1"), "Talos")
    }

    func testClusterUpgradeListsTheReleasesOfTheNodesOS() {
        XCTAssertEqual(
            releaseListVersion(offered: "v1.15.0-heimdall.3", nodeVersions: ["v1.14.1"]), "v1.15.0-heimdall.3")
        XCTAssertEqual(
            releaseListVersion(offered: "", nodeVersions: ["v1.15.0-heimdall.10", "v1.15.0-heimdall.2"]),
            "v1.15.0-heimdall.2")
        XCTAssertEqual(releaseListVersion(offered: "", nodeVersions: ["v1.14.1", "v1.13.5", ""]), "v1.13.5")
        XCTAssertEqual(releaseListVersion(offered: "", nodeVersions: []), "")
    }
}
