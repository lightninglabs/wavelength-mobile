import Foundation
import UserNotifications
import WalletKit

/// What the app shows about Pure Lightning, worked out from the wallet's own
/// report. The app stores only two things: whether to offer it, and that it
/// worked once.
struct PureLightning: Equatable {
    /// How far the user got with the one-time offer on the home screen.
    enum Offer: String {
        /// Nothing happened yet that makes the offer useful.
        case none = ""
        /// A payment used provider credit, which Pure Lightning would avoid.
        case useful
        /// The user said "Not now" or upgraded.
        case dismissed
        /// Pure Lightning worked once. From then on it stays out of sight.
        case settled
    }

    /// A line on the home screen, until Pure Lightning works for the first
    /// time or when money moves on-chain.
    enum HomeRow: Equatable {
        case settingUp
        case waiting(String)
        case movingOnChain(amountSat: Int64)
        case failed
    }

    var status: AutomaticChannelStatus?
    var offer = Offer.none

    /// Settings hides the row when the wallet's provider doesn't support it.
    var isOffered: Bool { status.map { $0.available || $0.enabled } ?? false }
    var isOn: Bool { status?.enabled ?? false }
    /// Turning off takes a while: the wallet first closes its channel.
    var isTurningOff: Bool { status.map { !$0.enabled && $0.state != .off } ?? false }

    func showsOffer(balance: Balance?) -> Bool {
        guard offer == .useful, let status, status.available, !status.enabled,
              status.state == .off, let balance else { return false }
        return balance.confirmedSat >= status.requiredBalanceSat
    }

    /// Counts all money, also what is still arriving: it can be on its way back
    /// from a channel that just closed.
    func needsMoreBalance(_ balance: Balance) -> Bool {
        status.map { balance.totalSat < $0.requiredBalanceSat } ?? false
    }

    func homeRow(balance: Balance?) -> HomeRow? {
        guard let status else { return nil }
        if status.state == .movingOnChain { return .movingOnChain(amountSat: balance?.channelSat ?? 0) }
        guard offer != .settled else { return nil }
        switch status.state {
        case .settingUp: return .settingUp
        case .waitingForFunds: return .waiting("Starts after your funds confirm")
        case .waitingForRefresh: return .waiting("Starts after your balance refreshes")
        case .retrying: return failedToStart(balance: balance) ? .failed : nil
        default: return nil
        }
    }

    /// The wallet retries a failed step. Without money set up for Lightning the
    /// step was the start, unless the amount could not be read yet.
    func failedToStart(balance: Balance?) -> Bool {
        guard let status, status.enabled, status.state == .retrying, let balance else { return false }
        return balance.channelSat ?? 0 == 0 && balance.channelIncomplete != true
    }

    /// Names money that is not in the balance yet or cannot be sent right now.
    func balanceNote(balance: Balance?) -> String? {
        if let balance, balance.channelIncomplete == true, balance.channelSat ?? 0 == 0 {
            return "Part of your balance is still loading"
        }
        guard case .movingOnChain(let amount) = homeRow(balance: balance), amount > 0 else { return nil }
        return "\(WalletFormatting.sats(amount)) moving on-chain"
    }
}

/// A local reminder for a phone that could not refresh in the background.
/// Opening the app is all it takes: the wallet then refreshes on its own.
enum RefreshReminder {
    /// The wallet starts to refresh 144 blocks before the money would move on
    /// chain. A reminder before that would ask the user to open the app in vain.
    static let blocksBeforeMove: Int64 = 120
    static let secondsPerBlock: TimeInterval = 600

    /// Seconds from now until the reminder, or nil when none is needed.
    static func delay(_ status: AutomaticChannelStatus?) -> TimeInterval? {
        guard let status, status.blocksUntilOnChain > blocksBeforeMove else { return nil }
        return TimeInterval(status.blocksUntilOnChain - blocksBeforeMove) * secondsPerBlock
    }

    static func request(network: WalletNetwork, delay: TimeInterval) -> UNNotificationRequest {
        let content = UNMutableNotificationContent()
        content.title = "Refresh your balance"
        // The lock screen shows this, so it names no amount. The app may show
        // another wallet by then, so it names the one to open.
        content.body = "Open your \(network.title) wallet to refresh your balance. Otherwise it moves on-chain."
        content.sound = .default
        return UNNotificationRequest(identifier: identifier(network), content: content,
                                     trigger: UNTimeIntervalNotificationTrigger(timeInterval: delay, repeats: false))
    }

    static func identifier(_ network: WalletNetwork) -> String { "refresh-reminder.\(network.rawValue)" }

    /// Replace the pending reminder with one for the current status.
    static func update(_ status: AutomaticChannelStatus?, network: WalletNetwork) {
        let center = UNUserNotificationCenter.current()
        guard let delay = delay(status) else {
            center.removePendingNotificationRequests(withIdentifiers: [identifier(network)])
            return
        }
        center.add(request(network: network, delay: delay))
    }
}
