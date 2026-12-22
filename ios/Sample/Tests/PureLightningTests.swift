import UserNotifications
import WalletKit
import XCTest
@testable import Wavelength

@MainActor
final class PureLightningTests: XCTestCase {
    func testStatusDecodesAndTreatsNewerStatesAsWorkInProgress() throws {
        let status = try decode(AutomaticChannelStatus.self, #"""
        {"Available":true,"Enabled":true,"State":"ready","RequiredBalanceSat":42000,
         "BlocksUntilOnChain":1008,"LastError":""}
        """#)
        XCTAssertEqual(status, self.status(.ready, blocks: 1008))
        let newer = try decode(AutomaticChannelStatus.self, #"""
        {"Available":true,"Enabled":true,"State":"splicing","RequiredBalanceSat":42000,
         "BlocksUntilOnChain":0,"LastError":""}
        """#)
        XCTAssertEqual(newer.state, .settingUp)
    }

    func testBalanceKeepsChannelMoneyInTheTotal() throws {
        let before = try balance(confirmed: 84_250)
        let ready = try balance(confirmed: 43_250, channel: 41_000, spendable: 39_000)
        XCTAssertEqual(before.totalSat, ready.totalSat)
        XCTAssertEqual(ready.pendingSat, 0)

        let unreadable = try balance(confirmed: 44_000, incomplete: true)
        let kept = unreadable.keepingChannel(from: ready)
        XCTAssertEqual(kept.totalSat, 85_000, "New funds count, and the channel money does not vanish")
        XCTAssertEqual(kept.channelSpendableSat, 0)
        XCTAssertEqual(unreadable.keepingChannel(from: nil).totalSat, 44_000)
        XCTAssertEqual(before.keepingChannel(from: ready).totalSat, 84_250, "A closed channel leaves the total")
    }

    func testOfferNeedsAReasonEnoughBalanceAndASupportedProvider() throws {
        let enough = try balance(confirmed: 42_000)
        var feature = PureLightning(status: status(.off, enabled: false), offer: .useful)
        XCTAssertTrue(feature.showsOffer(balance: enough))
        XCTAssertFalse(feature.showsOffer(balance: try balance(confirmed: 41_999)))
        XCTAssertFalse(feature.showsOffer(balance: nil))
        for offer in [PureLightning.Offer.none, .dismissed] {
            feature.offer = offer
            XCTAssertFalse(feature.showsOffer(balance: enough))
            XCTAssertTrue(feature.isOffered, "Settings keeps the row")
        }
        feature = PureLightning(status: status(.off, enabled: false, available: false), offer: .useful)
        XCTAssertFalse(feature.showsOffer(balance: enough))
        XCTAssertFalse(feature.isOffered)
        feature.status = status(.ready, available: false)
        XCTAssertTrue(feature.isOffered, "A user can always turn it off")
    }

    func testHomeShowsOnlyWhatIsNotSettled() throws {
        let balance = try balance(confirmed: 43_250, channel: 41_000)
        func row(_ state: AutomaticChannelStatus.State) -> PureLightning.HomeRow? {
            PureLightning(status: status(state)).homeRow(balance: balance)
        }
        for state in [AutomaticChannelStatus.State.off, .ready, .needsBalance, .turningOff] {
            XCTAssertNil(row(state))
        }
        XCTAssertEqual(row(.settingUp), .settingUp)
        XCTAssertEqual(row(.waitingForFunds), .waiting("Starts after your funds confirm"))
        XCTAssertEqual(row(.waitingForRefresh), .waiting("Starts after your balance refreshes"))
        XCTAssertEqual(row(.refreshing), .refreshing(amountSat: 41_000))
        XCTAssertEqual(row(.movingOnChain), .movingOnChain(amountSat: 41_000))
        XCTAssertEqual(row(.retrying), .refreshing(amountSat: 41_000), "Money is set up, so nothing failed to start")
        XCTAssertEqual(PureLightning(status: status(.retrying))
            .homeRow(balance: try self.balance(confirmed: 84_250)), .failed)
        let retrying = PureLightning(status: status(.retrying))
        XCTAssertNil(retrying.homeRow(balance: nil), "An unread balance proves nothing")
        XCTAssertNil(retrying.homeRow(balance: try self.balance(confirmed: 43_250, incomplete: true)))
        XCTAssertNil(PureLightning(status: status(.retrying, enabled: false))
            .homeRow(balance: try self.balance(confirmed: 84_250)), "Try again would turn it back on")
        XCTAssertNil(PureLightning().homeRow(balance: balance))
    }

    func testBalanceNoteNamesMoneyThatIsMissingOrCannotBeSent() throws {
        let split = try balance(confirmed: 43_250, channel: 41_000)
        XCTAssertEqual(PureLightning(status: status(.refreshing)).balanceNote(balance: split),
                       "\(WalletFormatting.sats(41_000)) refreshing")
        let ready = PureLightning(status: status(.ready))
        XCTAssertNil(ready.balanceNote(balance: split))
        let cold = try balance(confirmed: 43_250, incomplete: true)
        XCTAssertEqual(ready.balanceNote(balance: cold), "Part of your balance is still loading")
        XCTAssertNil(ready.balanceNote(balance: cold.keepingChannel(from: split)), "The last known amount is shown")
    }

    func testOnlyAPreviewThatSpendsCreditCounts() throws {
        func uses(applied: Int64, topup: Int64) throws -> Bool {
            try decode(CreditPreview.self, """
            {"MustUseCredit":false,"CreditAppliedSat":\(applied),"CreditShortfallSat":0,
             "CreditTopupSat":\(topup),"ArkFundingSat":1000}
            """).usesCredit
        }
        XCTAssertFalse(try uses(applied: 0, topup: 0))
        XCTAssertTrue(try uses(applied: 1, topup: 0))
        XCTAssertTrue(try uses(applied: 0, topup: 1))
    }

    func testLimitNoteAppearsOnlyWhenTheTotalCoversThePayment() throws {
        let feature = PureLightning(status: status(.ready))
        let balance = try balance(confirmed: 43_250, channel: 41_000, spendable: 39_000)
        func note(_ amount: Int64?, onChain: Bool = false) -> String? {
            feature.limitNote(amountSat: amount, onChain: onChain, balance: balance)
        }
        XCTAssertNil(note(nil))
        XCTAssertNil(note(43_250))
        XCTAssertNil(note(84_251), "The wallet's own error covers a payment above the total")
        XCTAssertEqual(note(60_000), "Up to \(WalletFormatting.sats(43_250)) available for one payment. To send more at once, turn off Pure Lightning in Settings.")

        let mostlyChannel = try self.balance(confirmed: 5_000, channel: 41_000, spendable: 39_000)
        XCTAssertNil(feature.limitNote(amountSat: 30_000, onChain: false, balance: mostlyChannel))
        XCTAssertNotNil(feature.limitNote(amountSat: 30_000, onChain: true, balance: mostlyChannel),
                        "On-chain sends cannot use channel money")
        let refreshing = PureLightning(status: status(.refreshing))
        XCTAssertEqual(refreshing.limitNote(amountSat: 60_000, onChain: false, balance: balance),
                       "Up to \(WalletFormatting.sats(43_250)) available for one payment. The rest of your balance is refreshing.")
        XCTAssertEqual(PureLightning(status: status(.turningOff, enabled: false))
            .limitNote(amountSat: 60_000, onChain: false, balance: balance),
                       "Up to \(WalletFormatting.sats(43_250)) available for one payment. Pure Lightning is turning off.")
        XCTAssertNil(refreshing.limitNote(amountSat: 60_000, onChain: false, balance: try self.balance(confirmed: 50_000)))
    }

    func testReminderComesOnceOpeningTheAppHelps() throws {
        XCTAssertNil(RefreshReminder.delay(nil))
        XCTAssertNil(RefreshReminder.delay(status(.settingUp)))
        XCTAssertNil(RefreshReminder.delay(status(.ready, blocks: 120)))
        let delay = try XCTUnwrap(RefreshReminder.delay(status(.ready, blocks: 1_128)))
        XCTAssertEqual(delay, 7 * 24 * 3600)
        let request = RefreshReminder.request(network: .signet, delay: delay)
        XCTAssertEqual(request.identifier, "refresh-reminder.signet")
        XCTAssertFalse(request.content.body.contains(where: \.isNumber), "A lock screen must not show amounts")
        XCTAssertTrue(request.content.body.contains("Signet wallet"), "Another wallet may be selected by then")
        XCTAssertEqual((request.trigger as? UNTimeIntervalNotificationTrigger)?.timeInterval, delay)
    }

    func testStoreReadsAnOffSettingOnceAndFollowsItWhileOn() async throws {
        let (defaults, suite) = isolatedDefaults()
        defer { defaults.removePersistentDomain(forName: suite) }
        var reads = 0
        var reminders: [Int64] = []
        var current = status(.off, enabled: false)
        let store = WalletStore(defaults: defaults, applicationIsActive: { true },
            readAutomaticChannel: { reads += 1; return current },
            submitAutomaticChannel: { enabled in
                current = self.status(enabled ? .settingUp : .turningOff, enabled: enabled)
                return current
            },
            updateRefreshReminder: { status, _ in reminders.append(status?.blocksUntilOnChain ?? 0) })
        await store.refreshPureLightning()
        await store.refreshPureLightning()
        XCTAssertEqual(reads, 1, "The answer comes from the swap service")

        try await store.setPureLightning(true)
        XCTAssertEqual(store.pureLightning.status?.state, .settingUp)
        current = status(.ready, blocks: 900)
        await store.refreshPureLightning()
        await store.refreshPureLightning()
        XCTAssertEqual(reads, 3)
        XCTAssertEqual(reminders, [0, 900], "An unchanged height keeps the reminder")

        try await store.setPureLightning(false)
        current = status(.off, enabled: false)
        await store.refreshPureLightning()
        await store.refreshPureLightning()
        XCTAssertEqual(reads, 4, "Reading stops once the setting is off")
        XCTAssertEqual(reminders, [0, 900, 0])
    }

    func testLostAnswerToAChangeIsReadAgain() async throws {
        let (defaults, suite) = isolatedDefaults()
        defer { defaults.removePersistentDomain(forName: suite) }
        var current = status(.off, enabled: false)
        let store = WalletStore(defaults: defaults, applicationIsActive: { true },
            readAutomaticChannel: { current },
            submitAutomaticChannel: { _ in
                current = self.status(.settingUp)
                throw URLError(.networkConnectionLost)
            }, updateRefreshReminder: { _, _ in })
        store.offerPureLightning()
        await store.refreshPureLightning()
        do {
            try await store.setPureLightning(true)
            XCTFail("The error must reach the user")
        } catch {}
        XCTAssertEqual(store.pureLightning.status?.state, .off)
        await store.refreshPureLightning()
        XCTAssertEqual(store.pureLightning.status?.state, .settingUp)
    }

    func testReadThatOverlapsAChangeIsDropped() async throws {
        let (defaults, suite) = isolatedDefaults()
        defer { defaults.removePersistentDomain(forName: suite) }
        var release: CheckedContinuation<Void, Never>?
        let store = WalletStore(defaults: defaults, applicationIsActive: { true },
            readAutomaticChannel: {
                await withCheckedContinuation { release = $0 }
                return self.status(.off, enabled: false)
            },
            submitAutomaticChannel: { _ in self.status(.settingUp) },
            updateRefreshReminder: { _, _ in })
        store.offerPureLightning()
        let read = Task { await store.refreshPureLightning() }
        while release == nil { await Task.yield() }
        try await store.setPureLightning(true)
        release?.resume()
        await read.value
        XCTAssertEqual(store.pureLightning.status?.state, .settingUp)
        XCTAssertEqual(store.pureLightning.offer, .dismissed, "An upgrade answers the offer")
    }

    func testFailedReadKeepsTheLastStatus() async {
        let (defaults, suite) = isolatedDefaults()
        defer { defaults.removePersistentDomain(forName: suite) }
        var fails = false
        let store = WalletStore(defaults: defaults, readAutomaticChannel: {
            if fails { throw URLError(.timedOut) }
            return self.status(.ready, blocks: 900)
        }, updateRefreshReminder: { _, _ in })
        await store.refreshPureLightning()
        fails = true
        await store.refreshPureLightning()
        XCTAssertEqual(store.pureLightning.status?.state, .ready)
    }

    func testOfferAnswerSurvivesRelaunchPerNetwork() {
        let (defaults, suite) = isolatedDefaults()
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set("signet", forKey: "selectedNetwork")
        let store = WalletStore(defaults: defaults)
        XCTAssertEqual(store.pureLightning.offer, .none)
        store.offerPureLightning()
        XCTAssertEqual(WalletStore(defaults: defaults).pureLightning.offer, .useful)
        store.dismissPureLightningOffer()
        store.offerPureLightning()
        XCTAssertEqual(WalletStore(defaults: defaults).pureLightning.offer, .dismissed, "Not now is final")
        defaults.set("testnet", forKey: "selectedNetwork")
        XCTAssertEqual(WalletStore(defaults: defaults).pureLightning.offer, .none)
    }

    private func isolatedDefaults() -> (UserDefaults, String) {
        let suite = "pure-lightning-" + UUID().uuidString
        return (UserDefaults(suiteName: suite)!, suite)
    }

    private func status(_ state: AutomaticChannelStatus.State, enabled: Bool = true, available: Bool = true,
                        blocks: Int64 = 0) -> AutomaticChannelStatus {
        AutomaticChannelStatus(available: available, enabled: enabled, state: state,
                               requiredBalanceSat: 42_000, blocksUntilOnChain: blocks)
    }

    private func balance(confirmed: Int64, channel: Int64 = 0, spendable: Int64 = 0,
                         incomplete: Bool = false) throws -> Balance {
        try decode(Balance.self, """
        {"ConfirmedSat":\(confirmed),"PendingInSat":0,"PendingOutSat":0,"ChannelSat":\(channel),
         "ChannelSpendableSat":\(spendable),"ChannelIncomplete":\(incomplete)}
        """)
    }

    private func decode<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
        try JSONDecoder().decode(type, from: Data(json.utf8))
    }
}
