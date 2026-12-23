#if DEBUG
import SwiftUI
import WalletKit

/// The real home screen over a wallet that exists only in memory. UI tests and
/// screenshots use it: `--pure-lightning-test <state>`, where the state is one
/// of the SDK's names or `offer`.
struct PureLightningFixtureView: View {
    static let argument = "--pure-lightning-test"
    @StateObject private var store: WalletStore
    private let name: String

    init() {
        let arguments = ProcessInfo.processInfo.arguments
        let name = arguments.firstIndex(of: Self.argument).flatMap { index in
            arguments.indices.contains(index + 1) ? arguments[index + 1] : nil
        } ?? "offer"
        self.name = name
        _store = StateObject(wrappedValue: Self.store(name))
    }

    var body: some View {
        WalletShellView().environmentObject(store)
            .task {
                store.showFixture(activity: Self.activity)
                if name == "offer" { store.offerPureLightning() }
                await store.refreshBalanceSnapshot()
                await store.refreshPureLightning()
            }
    }

    private static func store(_ name: String) -> WalletStore {
        let suite = "pure-lightning-fixture"
        let defaults = UserDefaults(suiteName: suite)!
        defaults.removePersistentDomain(forName: suite)
        let isLow = name == "low_balance"
        var state = name == "offer" || isLow ? AutomaticChannelStatus.State.off
            : AutomaticChannelStatus.State(rawValue: name) ?? .settingUp
        func status() -> AutomaticChannelStatus {
            AutomaticChannelStatus(available: true, enabled: state != .off && state != .turningOff, state: state,
                                   requiredBalanceSat: 42_000, blocksUntilOnChain: 0,
                                   lastError: state == .retrying ? "open channel: connection lost" : "")
        }
        return WalletStore(
            defaults: defaults, applicationIsActive: { true },
            readBalance: { try JSONDecoder().decode(Balance.self, from: Data(balance(isLow ? .needsBalance : state).utf8)) },
            readAutomaticChannel: { status() },
            submitAutomaticChannel: { enabled in
                state = enabled ? .settingUp : .turningOff
                return status()
            },
            updateRefreshReminder: { _, _ in })
    }

    private static func balance(_ state: AutomaticChannelStatus.State) -> String {
        switch state {
        case .ready, .refreshing, .movingOnChain:
            return #"{"ConfirmedSat":43250,"PendingInSat":0,"PendingOutSat":0,"ChannelSat":41000}"#
        case .waitingForFunds:
            return #"{"ConfirmedSat":0,"PendingInSat":84250,"PendingOutSat":0}"#
        case .needsBalance:
            return #"{"ConfirmedSat":8400,"PendingInSat":0,"PendingOutSat":0}"#
        default:
            return #"{"ConfirmedSat":84250,"PendingInSat":0,"PendingOutSat":0}"#
        }
    }

    private static let activity = #"""
    {"Entries":[
      {"ID":"c","Kind":"send","Status":"complete","AmountSat":-420,"FeeSat":2,"Counterparty":"","Note":"Coffee",
       "CreatedAt":"2026-12-22T09:12:00Z","UpdatedAt":"2026-12-22T09:12:00Z"},
      {"ID":"b","Kind":"receive","Status":"complete","AmountSat":20000,"FeeSat":0,"Counterparty":"","Note":"",
       "CreatedAt":"2026-12-21T17:40:00Z","UpdatedAt":"2026-12-21T17:40:00Z"},
      {"ID":"a","Kind":"send","Status":"complete","AmountSat":-21,"FeeSat":1,"Counterparty":"","Note":"Podcast tip",
       "CreatedAt":"2026-12-21T08:03:00Z","UpdatedAt":"2026-12-21T08:03:00Z"}],
     "Total":3,"HasMore":false}
    """#
}
#endif
