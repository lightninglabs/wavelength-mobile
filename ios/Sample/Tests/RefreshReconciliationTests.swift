import XCTest
import WalletKit
@testable import Wavelength

@MainActor
final class RefreshReconciliationTests: XCTestCase {
    func testExpiryGroupsCombineDisplayedEstimatesAndSortSoonestFirst() throws {
        let funds = [
            try fund("unknown", amount: 2000, expiry: nil),
            try fund("later", amount: 40000, expiry: 2440),
            try fund("first", amount: 50000, expiry: 1432),
            try fund("second", amount: 30000, expiry: 1436),
            try fund("expired-at-tip", amount: 1000, expiry: 1000),
            try fund("almost-expired", amount: 4000, expiry: 1004),
        ]
        XCTAssertEqual(RefreshExpiryGroup.group(funds, at: 1000), [
            .init(expiry: .expired, amountSat: 1000),
            .init(expiry: .lessThanAnHour, amountSat: 4000),
            .init(expiry: .days(3), amountSat: 80000),
            .init(expiry: .days(10), amountSat: 40000),
            .init(expiry: .unknown, amountSat: 2000),
        ])
        XCTAssertEqual(RefreshExpiryGroup.group(funds, at: nil), [
            .init(expiry: .unknown, amountSat: 127000),
        ])
    }

    func testPartialSettlementReconcilesLegacySelectionAndReleasesNetworkGuard() async throws {
        let suite = "partial-refresh-" + UUID().uuidString
        let defaults = UserDefaults(suiteName: suite)!
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(suite)
        defer {
            defaults.removePersistentDomain(forName: suite)
            try? FileManager.default.removeItem(at: root)
        }
        let inputs = (0..<12).map { "input-\($0):0" }
        let original = RefreshOperation(outpoints: inputs, amountSat: 12000, status: "In progress")
        defaults.set("signet", forKey: "selectedNetwork")
        defaults.set(try JSONEncoder().encode(original), forKey: "signet.refresh")
        var observed: [String] = []
        var reads = 0
        var stops = 0
        let store = WalletStore(defaults: defaults, dataRoot: root, applicationIsActive: { true },
            startClient: { _ in }, stopClient: { stops += 1 }, observeRefresh: { selected in
                observed = selected
                reads += 1
                let remaining = reads == 1 ? Array(inputs[8...]) : Array(inputs[9...])
                return try self.observation(confirmed: 8, retry: reads == 1, remaining: remaining,
                                            available: Int64(remaining.count) * 1000)
            })
        XCTAssertNotNil(store.networkSwitchBlockedReason)
        await store.checkRefreshStatus()
        XCTAssertEqual(observed, inputs)
        XCTAssertEqual(store.refreshOperation?.status, "Partially refreshed")
        XCTAssertEqual(store.refreshOperation?.confirmedAmountSat, 8000)
        XCTAssertEqual(store.refreshOperation?.remainingAmountSat, 4000)
        XCTAssertEqual(store.refreshOperation?.outpoints, inputs, "The original request stays intact")
        XCTAssertEqual(store.refreshOperation?.remainingOutpoints, Array(inputs[8...]))
        XCTAssertEqual(store.refreshOperation?.isResolved, true)
        XCTAssertNotNil(store.pinnedRefresh, "A partial refresh still offers a retry")
        XCTAssertNil(store.refreshOperation?.completedReceipt)
        XCTAssertNil(store.networkSwitchBlockedReason)
        XCTAssertNil(store.refreshCheckError)
        XCTAssertFalse(store.isCheckingRefresh)
        XCTAssertEqual(stops, 0, "Observation does not restart or resubmit anything")
        await store.checkRefreshStatus()
        XCTAssertEqual(reads, 1, "A later spend of a released input cannot reopen the old attempt")
        XCTAssertEqual(store.refreshOperation?.status, "Partially refreshed")
        XCTAssertNil(store.networkSwitchBlockedReason)

        let reopened = WalletStore(defaults: defaults, dataRoot: root)
        XCTAssertEqual(reopened.refreshOperation?.status, "Partially refreshed")
        XCTAssertEqual(reopened.refreshOperation?.remainingOutpoints, Array(inputs[8...]))
        let changed = await store.switchNetwork(to: .mainnet)
        XCTAssertTrue(changed)
        XCTAssertEqual(store.network, .mainnet)
        let saved = try JSONDecoder().decode(RefreshOperation.self, from: XCTUnwrap(defaults.data(forKey: "signet.refresh")))
        XCTAssertEqual(saved.outpoints, inputs)
        XCTAssertEqual(saved.confirmedCount, 8)
    }

    func testConfirmedRefreshStopsPinningAndKeepsItsCompletionTimeAcrossLaunches() async throws {
        let suite = "complete-refresh-" + UUID().uuidString
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set("signet", forKey: "selectedNetwork")
        let original = RefreshOperation(outpoints: ["input:0"], amountSat: 6200, status: "In progress")
        defaults.set(try JSONEncoder().encode(original), forKey: "signet.refresh")
        var reads = 0
        let store = WalletStore(defaults: defaults, observeRefresh: { _ in
            reads += 1
            return try self.observation(confirmed: 1, retry: false, remaining: [], total: 1,
                                        refreshed: 6200, available: 0, complete: true)
        })
        XCTAssertNotNil(store.pinnedRefresh)
        let before = Date()
        await store.checkRefreshStatus()
        XCTAssertNil(store.pinnedRefresh)
        let receipt = try XCTUnwrap(store.refreshOperation?.completedReceipt)
        let completedAt = try XCTUnwrap(receipt.completedAt)
        XCTAssertGreaterThanOrEqual(completedAt, before)
        XCTAssertLessThanOrEqual(completedAt, Date())
        XCTAssertEqual(receipt.amountSat, 6200)
        await store.checkRefreshStatus()
        XCTAssertEqual(reads, 1)

        let reopened = WalletStore(defaults: defaults)
        XCTAssertNil(reopened.pinnedRefresh)
        XCTAssertEqual(reopened.refreshOperation?.completedReceipt?.completedAt, completedAt)
        XCTAssertEqual(reopened.refreshOperation?.completedReceipt?.id, receipt.id)

        // Build 32 encoded completed refreshes without a timestamp.
        defaults.set(Data(#"{"outpoints":["legacy:0"],"amountSat":66700,"status":"Complete"}"#.utf8), forKey: "signet.refresh")
        let upgraded = WalletStore(defaults: defaults)
        XCTAssertNil(upgraded.pinnedRefresh)
        XCTAssertEqual(upgraded.refreshOperation?.completedReceipt?.amountSat, 66700)
        XCTAssertNil(upgraded.refreshOperation?.completedReceipt?.completedAt)
    }

    func testStartingAnotherRefreshPreservesBothReceiptsAcrossRelaunch() async throws {
        let suite = "archived-refresh-" + UUID().uuidString
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set("signet", forKey: "selectedNetwork")
        let first = RefreshOperation(outpoints: ["first:0"], amountSat: 6200, status: "Complete",
                                     completedAt: Date(timeIntervalSince1970: 1_800_000_000))
        defaults.set(try JSONEncoder().encode(first), forKey: "signet.refresh")
        let store = WalletStore(defaults: defaults, applicationIsActive: { true },
            submitRefresh: { outpoints in
                XCTAssertEqual(outpoints, ["second:0"])
                // The native request can succeed even when its reply is lost.
                throw WalletActionError(message: "Refresh reply lost")
            }, observeRefresh: { outpoints in
                XCTAssertEqual(outpoints, ["second:0"])
                return try self.observation(confirmed: 1, retry: false, remaining: [], total: 1,
                                            refreshed: 2000, available: 0, complete: true)
            })
        do {
            try await store.startRefresh(outpoints: ["second:0"], amountSat: 2000)
            XCTFail("Expected the submission error")
        } catch {
            XCTAssertEqual(store.pinnedRefresh?.outpoints, ["second:0"])
        }
        let pending = WalletStore(defaults: defaults)
        XCTAssertEqual(pending.completedRefreshes.map(\.amountSat), [6200])

        await store.checkRefreshStatus()
        let reopened = WalletStore(defaults: defaults)
        XCTAssertNil(reopened.pinnedRefresh)
        XCTAssertEqual(reopened.completedRefreshes.map(\.amountSat), [6200, 2000])
        XCTAssertEqual(reopened.completedRefreshes.first?.completedAt, first.completedAt)
        XCTAssertEqual(reopened.completedRefreshes.last?.completedAt, store.refreshOperation?.completedAt)
    }

    func testLegacyReceiptBackfillsOnlyFromCompleteDatedSettlement() async throws {
        let suite = "legacy-refresh-date-" + UUID().uuidString
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set("signet", forKey: "selectedNetwork")
        defaults.set(Data(#"{"outpoints":["original:0"],"amountSat":66700,"status":"Complete"}"#.utf8),
                     forKey: "signet.refresh")

        var partialReads = 0
        let partial = WalletStore(defaults: defaults, observeRefresh: { _ in
            partialReads += 1
            return try self.observation(confirmed: 1, retry: true, remaining: [],
                                        complete: false, completedAtUnix: 1_795_000_000)
        })
        await partial.checkRefreshStatus()
        await partial.checkRefreshStatus()
        XCTAssertEqual(partialReads, 1)
        XCTAssertEqual(partial.refreshOperation?.status, "Complete")
        XCTAssertNil(partial.refreshOperation?.completedAt)

        let timestamp: Int64 = 1_795_000_000
        let complete = WalletStore(defaults: defaults, observeRefresh: { selected in
            XCTAssertEqual(selected, ["original:0"])
            return try self.observation(confirmed: 1, retry: false, remaining: [],
                                        complete: true, completedAtUnix: timestamp)
        })
        await complete.checkRefreshStatus()
        let reopened = WalletStore(defaults: defaults)
        XCTAssertEqual(reopened.completedRefreshes.count, 1)
        XCTAssertEqual(reopened.completedRefreshes.first?.amountSat, 66700)
        XCTAssertEqual(reopened.completedRefreshes.first?.completedAt,
                       Date(timeIntervalSince1970: TimeInterval(timestamp)))
        XCTAssertNil(reopened.pinnedRefresh)
    }

    func testInProgressReceiptUsesSettlementTimeBeforeAppWoke() async throws {
        let suite = "refresh-settlement-time-" + UUID().uuidString
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set("signet", forKey: "selectedNetwork")
        let pending = RefreshOperation(outpoints: ["input:0"], amountSat: 6200, status: "In progress")
        defaults.set(try JSONEncoder().encode(pending), forKey: "signet.refresh")
        let timestamp: Int64 = 1_795_000_000
        let store = WalletStore(defaults: defaults, observeRefresh: { _ in
            try self.observation(confirmed: 1, retry: false, remaining: [], total: 1,
                                 refreshed: 6200, available: 0, complete: true, completedAtUnix: timestamp)
        })
        XCTAssertNotNil(store.pinnedRefresh)
        await store.checkRefreshStatus()
        let reopened = WalletStore(defaults: defaults)
        XCTAssertNil(reopened.pinnedRefresh)
        XCTAssertEqual(reopened.completedRefreshes.first?.completedAt,
                       Date(timeIntervalSince1970: TimeInterval(timestamp)))
    }

    func testRestartDropsOldCheckAndAdmitsAnotherCheckOnTheSameNetwork() async throws {
        let suite = "restart-refresh-" + UUID().uuidString
        let defaults = UserDefaults(suiteName: suite)!
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(suite)
        defer {
            defaults.removePersistentDomain(forName: suite)
            try? FileManager.default.removeItem(at: root)
        }
        defaults.set("signet", forKey: "selectedNetwork")
        // A pre-upgrade operation has no identifier or progress fields.
        defaults.set(Data(#"{"outpoints":["old:0","remaining:0"],"amountSat":2000,"status":"In progress"}"#.utf8), forKey: "signet.refresh")
        var pending: CheckedContinuation<RefreshObservation, Error>?
        var reads = 0
        let store = WalletStore(defaults: defaults, dataRoot: root,
            startClient: { _ in }, stopClient: {}, observeRefresh: { _ in
                reads += 1
                if reads == 1 {
                    return try await withCheckedThrowingContinuation { pending = $0 }
                }
                return try self.observation(confirmed: 1, retry: true, remaining: ["remaining:0"], total: 2, refreshed: 1000, available: 1000)
            })
        let old = Task { await store.checkRefreshStatus() }
        while pending == nil { await Task.yield() }
        XCTAssertTrue(store.isCheckingRefresh)
        await store.start()
        XCTAssertFalse(store.isCheckingRefresh)
        pending?.resume(returning: try observation(confirmed: 1, retry: true, remaining: ["remaining:0"], total: 2, refreshed: 1000, available: 1000))
        await old.value
        XCTAssertEqual(store.refreshOperation?.status, "In progress", "The old runtime cannot release the new runtime's guard")
        await store.checkRefreshStatus()
        XCTAssertEqual(reads, 2)
        XCTAssertEqual(store.refreshOperation?.status, "Partially refreshed")
        XCTAssertFalse(store.isCheckingRefresh)
    }

    func testUnresolvedOrFailedObservationRetainsEvidenceAndNetworkGuard() async throws {
        for fails in [false, true] {
            let suite = "unresolved-refresh-" + UUID().uuidString
            let defaults = UserDefaults(suiteName: suite)!
            defer { defaults.removePersistentDomain(forName: suite) }
            defaults.set("signet", forKey: "selectedNetwork")
            let original = RefreshOperation(outpoints: ["settled:0", "unknown:0"], amountSat: 2000, status: "In progress")
            defaults.set(try JSONEncoder().encode(original), forKey: "signet.refresh")
            let store = WalletStore(defaults: defaults, observeRefresh: { _ in
                if fails { throw WalletActionError(message: "Local read failed") }
                return try self.observation(confirmed: 1, retry: false, remaining: [], total: 2, refreshed: 1000, available: 0)
            })
            await store.checkRefreshStatus()
            XCTAssertNotNil(store.networkSwitchBlockedReason)
            XCTAssertEqual(store.refreshOperation?.status, "In progress")
            XCTAssertEqual(store.refreshOperation?.outpoints, original.outpoints)
            XCTAssertEqual(store.refreshOperation?.isResolved, false)
            XCTAssertEqual(store.refreshCheckError != nil, fails)
            XCTAssertFalse(store.isCheckingRefresh)
            if fails {
                let failures = DiagnosticJournal.shared.entries.filter { $0.message == "Refresh status check failed" }.count
                await store.checkRefreshStatus()
                XCTAssertEqual(DiagnosticJournal.shared.entries.filter { $0.message == "Refresh status check failed" }.count, failures,
                               "Repeated failed polls must not evict useful host-log history")
            }
        }
    }

    private func fund(_ id: String, amount: Int64, expiry: Int32?) throws -> WalletVTXO {
        var object: [String: Any] = ["Outpoint": id, "AmountSat": amount, "Status": "live", "CommitmentTxid": ""]
        if let expiry { object["BatchExpiry"] = expiry }
        return try JSONDecoder().decode(WalletVTXO.self, from: JSONSerialization.data(withJSONObject: object))
    }

    private func observation(confirmed: Int, retry: Bool, remaining: [String], total: Int = 12,
                             refreshed: Int64 = 8000, available: Int64 = 4000,
                             complete: Bool = false, completedAtUnix: Int64? = nil) throws -> RefreshObservation {
        var object: [String: Any] = ["Complete": complete, "RetryAllowed": retry, "ConfirmedCount": confirmed,
            "ConfirmedAmountSat": refreshed, "Total": total, "RemainingOutpoints": remaining, "RemainingAmountSat": available]
        if let completedAtUnix { object["CompletedAtUnix"] = completedAtUnix }
        return try JSONDecoder().decode(RefreshObservation.self, from: JSONSerialization.data(withJSONObject: object))
    }
}
