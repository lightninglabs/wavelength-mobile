import Foundation
import UserNotifications
import WalletKit

/// What the app shows about Pure Lightning, worked out from the wallet's own
/// report. The app stores nothing about progress: only whether to offer it.
struct PureLightning: Equatable {
    /// The one-time offer on the home screen.
    enum Offer: String {
        /// Nothing happened yet that makes the offer useful.
        case none = ""
        /// A payment used provider credit, which Pure Lightning would avoid.
        case useful
        /// The user said "Not now" or upgraded.
        case dismissed
    }

    /// A line on the home screen. Most states need none.
    enum HomeRow: Equatable {
        case settingUp
        case waiting(String)
        case refreshing(amountSat: Int64)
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

    func homeRow(balance: Balance?) -> HomeRow? {
        guard let status else { return nil }
        let amount = balance?.channelSat ?? 0
        switch status.state {
        case .off, .ready, .needsBalance, .turningOff: return nil
        case .settingUp: return .settingUp
        case .waitingForFunds: return .waiting("Starts after your funds confirm")
        case .waitingForRefresh: return .waiting("Starts after your balance refreshes")
        case .refreshing: return .refreshing(amountSat: amount)
        case .movingOnChain: return .movingOnChain(amountSat: amount)
        // A failed step is retried. Only a failed start is worth telling, and
        // an amount that could not be read yet does not prove one.
        case .retrying:
            guard status.enabled, let balance else { return nil }
            if amount > 0 { return .refreshing(amountSat: amount) }
            return balance.channelIncomplete == true ? nil : .failed
        }
    }

    /// Names money that is not in the balance yet or cannot be sent right now.
    func balanceNote(balance: Balance?) -> String? {
        if let balance, balance.channelIncomplete == true, balance.channelSat ?? 0 == 0 {
            return "Part of your balance is still loading"
        }
        switch homeRow(balance: balance) {
        case .refreshing(let amount) where amount > 0: return "\(WalletFormatting.sats(amount)) refreshing"
        case .movingOnChain(let amount) where amount > 0: return "\(WalletFormatting.sats(amount)) moving on-chain"
        default: return nil
        }
    }

    /// Payments do not combine the two parts of a balance, so one payment can
    /// be too large although the total covers it. Nil means it fits.
    func limitNote(amountSat: Int64?, onChain: Bool, balance: Balance?) -> String? {
        guard let amountSat, let balance, let channel = balance.channelSat, channel > 0,
              amountSat <= balance.confirmedSat + channel else { return nil }
        let spendable = onChain ? 0 : balance.channelSpendableSat ?? 0
        let limit = max(balance.confirmedSat, spendable)
        guard amountSat > limit else { return nil }
        let available = "Up to \(WalletFormatting.sats(limit)) available for one payment."
        switch status?.state {
        case .movingOnChain: return "\(available) The rest of your balance is moving on-chain."
        case _ where isTurningOff: return "\(available) Pure Lightning is turning off."
        case .refreshing, .retrying: return "\(available) The rest of your balance is refreshing."
        default: return "\(available) To send more at once, turn off Pure Lightning in Settings."
        }
    }
}

/// A local reminder for a phone that stays off for too long. Opening the app is
/// all it takes: the wallet then refreshes on its own.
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
        content.body = "Open your \(network.title) wallet to refresh part of your balance. Otherwise it moves on-chain."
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
