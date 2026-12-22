import SwiftUI
import WalletKit

/// Explains Pure Lightning and turns it on or off. The home screen opens it as
/// a sheet, Settings as a page.
struct PureLightningView: View {
    var onClose: (() -> Void)? = nil
    @EnvironmentObject private var store: WalletStore
    @State private var isChanging = false
    @State private var error: String?

    private var feature: PureLightning { store.pureLightning }

    var body: some View {
        WalletPage {
            if feature.isOn || feature.isTurningOff {
                active
            } else if let status = feature.status, let balance = store.balance,
                      balance.confirmedSat < status.requiredBalanceSat {
                needsBalance(status, balance)
            } else {
                offer
            }
            if let error {
                Text(error).font(.footnote).foregroundStyle(WalletTheme.secondary)
                    .accessibilityIdentifier("pureLightning.error")
            }
        }
        .navigationTitle("Pure Lightning").navigationBarTitleDisplayMode(.inline)
    }

    private var offer: some View {
        VStack(alignment: .leading, spacing: 24) {
            title("Send small amounts without provider credit")
            detail("Up to half of your balance is set up for Lightning. It still counts as your balance. You can keep using your wallet while it sets up.")
            detail(smallUseCost)
            Button { change(true) } label: {
                if isChanging { ProgressView() } else { Text("Upgrade") }
            }
            .buttonStyle(WalletButtonStyle()).disabled(isChanging || feature.status == nil)
            .accessibilityIdentifier("pureLightning.upgrade")
        }
    }

    private func needsBalance(_ status: AutomaticChannelStatus, _ balance: Balance) -> some View {
        VStack(alignment: .leading, spacing: 24) {
            title("You need a little more balance")
            Text("Pure Lightning needs at least \(WalletFormatting.sats(status.requiredBalanceSat)) in your wallet.")
            HStack {
                Text("Your balance").foregroundStyle(WalletTheme.secondary)
                Spacer()
                Text(WalletFormatting.sats(balance.confirmedSat)).monospacedDigit()
            }
            detail("You can still send and receive as usual.")
        }
    }

    private var active: some View {
        VStack(alignment: .leading, spacing: 24) {
            Toggle("Pure Lightning", isOn: Binding(get: { feature.isOn }, set: change))
                .disabled(isChanging)
                .accessibilityIdentifier("pureLightning.toggle")
            WalletDivider()
            if feature.homeRow(balance: store.balance) == .failed {
                title("Pure Lightning isn’t set up")
                Text("Setup didn’t finish. Your balance hasn’t changed.")
                detail("You can still send and receive as usual.")
                if let reason = feature.status?.lastError, !reason.isEmpty {
                    DisclosureGroup("Technical details") {
                        Text(reason).font(.footnote).foregroundStyle(WalletTheme.secondary)
                            .textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading).padding(.top, 12)
                    }
                }
                Button { change(true) } label: {
                    if isChanging { ProgressView() } else { Text("Try again") }
                }
                .buttonStyle(WalletButtonStyle()).disabled(isChanging)
                .accessibilityIdentifier("pureLightning.retry")
            } else {
                WalletStatus(text: statusText, pending: isPending, complete: feature.status?.state == .ready)
                    .accessibilityIdentifier("pureLightning.status")
                detail(smallUseCost)
            }
        }
    }

    /// The provider can't hold less than 1,000 sats, so the wallet rounds up a
    /// smaller share when it takes the rest back.
    private let smallUseCost = "If you use it but send less than 1,000 sats before a refresh or before you turn it off, you pay the difference."

    private var statusText: String {
        switch feature.status?.state {
        case .ready: return "Ready"
        case .waitingForFunds: return "Starts after your funds confirm"
        case .waitingForRefresh: return "Starts after your balance refreshes"
        case .needsBalance:
            return "Starts when your balance reaches \(WalletFormatting.sats(feature.status?.requiredBalanceSat ?? 0))"
        case .retrying where feature.isTurningOff: return "Turning off"
        case .refreshing, .retrying: return "Your balance is refreshing"
        case .movingOnChain: return "Part of your balance is moving on-chain"
        case .turningOff: return "Turning off"
        case .off, .settingUp, nil: return "Setting up"
        }
    }

    private var isPending: Bool {
        switch feature.status?.state {
        case .ready, .waitingForFunds, .waitingForRefresh, .needsBalance: return false
        default: return true
        }
    }

    private func title(_ text: String) -> some View {
        Text(text).font(.title2.weight(.medium)).accessibilityAddTraits(.isHeader)
            .fixedSize(horizontal: false, vertical: true)
    }

    private func detail(_ text: String) -> some View {
        Text(text).foregroundStyle(WalletTheme.secondary).fixedSize(horizontal: false, vertical: true)
    }

    private func change(_ enabled: Bool) {
        guard !isChanging else { return }
        isChanging = true
        error = nil
        Task {
            defer { isChanging = false }
            do {
                try await store.setPureLightning(enabled)
                onClose?()
                // A refusal costs the reminder and nothing else, so nothing
                // waits for the answer.
                if enabled { Task { await WalletNotifications.shared.requestReminderPermission() } }
            } catch {
                self.error = error.walletMessage
            }
        }
    }
}

/// The offer on the home screen, shown until the user answers it once.
struct PureLightningOffer: View {
    let learnMore: () -> Void
    let dismiss: () -> Void

    var body: some View {
        WalletNotice(title: "Upgrade to Pure Lightning", message: "Send small amounts without provider credit.") {
            Button("Learn more", action: learnMore).accessibilityIdentifier("pureLightning.learnMore")
            Spacer()
            Button("Not now", action: dismiss).foregroundStyle(WalletTheme.secondary)
                .accessibilityIdentifier("pureLightning.notNow")
        }
    }
}

/// Says what the wallet is doing while Pure Lightning is not simply working.
struct PureLightningHomeRow: View {
    let row: PureLightning.HomeRow

    var body: some View {
        switch row {
        case .settingUp: line("Pure Lightning", icon: "bolt", status: "Setting up", pending: true)
        case .waiting(let reason): line("Pure Lightning", icon: "bolt", status: reason)
        case .failed: line("Pure Lightning", icon: "bolt", status: "Isn’t set up")
        case .refreshing(let amount):
            line("Refresh", icon: "arrow.triangle.2.circlepath", status: "In progress", pending: true, amount: amount)
        case .movingOnChain(let amount):
            line("Moving on-chain", icon: "link", status: "In progress", pending: true, amount: amount)
        }
    }

    private func line(_ title: String, icon: String, status: String, pending: Bool = false,
                      amount: Int64 = 0) -> some View {
        HStack(alignment: .top, spacing: 14) {
            Image(systemName: icon).frame(width: 24).padding(.top, 3)
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text(title)
                    Spacer()
                    if amount > 0 { Text(WalletFormatting.sats(amount)).monospacedDigit() }
                }
                WalletStatus(text: status, pending: pending, textStyle: .caption)
                    .foregroundStyle(WalletTheme.secondary)
            }
        }
        .padding(.vertical, 17).contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

/// A quiet card for something the user may want to act on.
struct WalletNotice<Actions: View>: View {
    let title: String
    let message: String
    @ViewBuilder let actions: () -> Actions

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.body.weight(.medium)).accessibilityAddTraits(.isHeader)
            Text(message).font(.subheadline).foregroundStyle(WalletTheme.secondary)
                .fixedSize(horizontal: false, vertical: true)
            HStack(content: actions).font(.subheadline.weight(.medium)).padding(.top, 4)
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(WalletTheme.surface, in: RoundedRectangle(cornerRadius: 15, style: .continuous))
        .buttonStyle(.plain)
    }
}
