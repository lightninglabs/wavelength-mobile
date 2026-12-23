import SwiftUI
import WalletKit

/// A single smooth wave, shared by the wordmark and launch artwork.
struct WavelengthMark: View {
    let size: CGFloat
    var body: some View {
        WavelengthWave()
            .stroke(WalletTheme.foreground,
                    style: StrokeStyle(lineWidth: max(2, size * 0.055), lineCap: .round))
            .frame(width: size, height: size * 0.42)
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }
}

private struct WavelengthWave: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: rect.minX + rect.width * 0.04, y: rect.midY))
        path.addCurve(to: CGPoint(x: rect.midX, y: rect.midY),
                      control1: CGPoint(x: rect.width * 0.22, y: rect.minY),
                      control2: CGPoint(x: rect.width * 0.28, y: rect.minY))
        path.addCurve(to: CGPoint(x: rect.width * 0.96, y: rect.midY),
                      control1: CGPoint(x: rect.width * 0.72, y: rect.maxY),
                      control2: CGPoint(x: rect.width * 0.78, y: rect.maxY))
        return path
    }
}

struct WavelengthWordmark: View {
    var body: some View {
        HStack(spacing: 9) {
            WavelengthMark(size: 28)
            Text("wavelength").font(.title3.weight(.medium))
        }
        .foregroundStyle(WalletTheme.foreground)
        .accessibilityElement(children: .combine)
    }
}

/// The same quiet network row is available before and after wallet unlock.
struct NetworkSelectionButton: View {
    @EnvironmentObject private var store: WalletStore
    @State private var route: NetworkPickerRoute?
    var body: some View {
        Button { route = NetworkPickerRoute() } label: {
            HStack {
                Text("Network")
                Spacer()
                Text(store.network.title).foregroundStyle(WalletTheme.secondary)
                Image(systemName: "chevron.down").font(.caption).foregroundStyle(WalletTheme.secondary)
            }
            .padding(.vertical, 14)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!store.canChangeNetwork)
        .accessibilityIdentifier("wallet.network")
        .sheet(item: $route) { _ in NetworkSelectionView().environmentObject(store) }
    }
    private struct NetworkPickerRoute: Identifiable { let id = "network" }
}

private struct NetworkSelectionView: View {
    @EnvironmentObject private var store: WalletStore
    @Environment(\.presentationMode) private var presentationMode
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var proposedMainnet = false
    @State private var switching = false
    var body: some View {
        NavigationView {
            WalletPage {
                VStack(spacing: 0) {
                    ForEach(WalletNetwork.selectableNetworks, id: \.rawValue) { network in
                        Button { select(network) } label: {
                            HStack {
                                Text(network.title).font(.body.weight(.medium))
                                Spacer()
                                if store.network == network {
                                    Image(systemName: "checkmark").foregroundStyle(WalletTheme.action)
                                }
                            }
                            .frame(minHeight: 62)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .disabled(switching || store.networkSwitchBlockedReason != nil)
                        .accessibilityIdentifier("network.\(network.rawValue)")
                        .accessibilityAddTraits(store.network == network ? .isSelected : [])
                        if network == .mainnet && proposedMainnet {
                            VStack(alignment: .leading, spacing: 16) {
                                Text("Mainnet uses real bitcoin.")
                                    .font(.subheadline)
                                    .foregroundStyle(WalletTheme.secondary)
                                HStack(spacing: 12) {
                                    Button("Cancel") { proposedMainnet = false }
                                        .buttonStyle(WalletButtonStyle(secondary: true))
                                    Button("Use Mainnet") { switchTo(.mainnet) }
                                        .buttonStyle(WalletButtonStyle())
                                        .accessibilityIdentifier("network.confirmMainnet")
                                }
                                .disabled(switching || store.networkSwitchBlockedReason != nil)
                            }
                            .padding(.bottom, 20)
                            .transition(.opacity)
                        }
                        WalletDivider()
                    }
                }
                .animation(reduceMotion ? nil : .easeInOut(duration: 0.2), value: proposedMainnet)
                Text(store.networkSwitchBlockedReason ?? "Background updates use the selected wallet.")
                    .font(.footnote).foregroundStyle(WalletTheme.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if store.networkSwitchBlockedReason != nil {
                    NavigationLink(destination: RefreshWalletView()) {
                        WalletNavigationRow(title: "View refresh", icon: "arrow.triangle.2.circlepath")
                    }.buttonStyle(.plain)
                }
                if switching { WalletStatus(text: "Connecting", pending: true) }
            }
            .navigationTitle("Network").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Done") { presentationMode.wrappedValue.dismiss() }.disabled(switching)
                }
            }
            .interactiveDismissDisabled(switching)
        }.navigationViewStyle(.stack)
    }
    private func select(_ network: WalletNetwork) {
        guard network != store.network else { presentationMode.wrappedValue.dismiss(); return }
        if network == .mainnet { proposedMainnet = true } else { switchTo(network) }
    }
    private func switchTo(_ network: WalletNetwork) {
        switching = true
        Task {
            if await store.switchNetwork(to: network) {
                presentationMode.wrappedValue.dismiss()
            } else {
                switching = false
            }
        }
    }
}

struct WalletNavigationRow: View {
    let title: String
    var icon: String? = nil
    var value: String? = nil
    var body: some View {
        HStack(spacing: 14) {
            if let icon { Image(systemName: icon).frame(width: 24) }
            Text(title)
            Spacer()
            if let value { Text(value).foregroundStyle(WalletTheme.secondary) }
            Image(systemName: "chevron.right").font(.caption).foregroundStyle(WalletTheme.secondary)
        }
        .frame(minHeight: 44)
        .contentShape(Rectangle())
    }
}

struct ActivityRow: View {
    private let title: String
    private let amount: String
    private let amountColor: Color
    private let status: String
    private let pending: Bool
    private let time: String?
    private let icon: String

    init(entry: Entry) {
        title = entry.activityTitle
        amount = entry.activityAmountText
        amountColor = entry.activityAmountColor
        status = entry.displayStatus
        pending = entry.showsActivityProgress
        time = WalletFormatting.activityTime(entry.createdAt)
        icon = entry.kind == "refresh" ? "arrow.triangle.2.circlepath" :
            entry.kind == "exit" ? "arrow.up.right.square" :
            entry.isCredit ? "arrow.down.left" : "arrow.up.right"
    }

    init(refresh: CompletedRefresh) {
        title = "Refresh"
        amount = WalletFormatting.sats(refresh.amountSat)
        amountColor = WalletTheme.foreground
        status = "Complete"
        pending = false
        time = WalletFormatting.activityTime(for: refresh.completedAt) ?? "Date unavailable"
        icon = "arrow.triangle.2.circlepath"
    }

    var body: some View {
        HStack(alignment: .top, spacing: 14) {
            Image(systemName: icon)
                .font(.system(size: 19.2, weight: .regular))
                .frame(width: 24, height: 24)
                .foregroundStyle(WalletTheme.foreground)
                .accessibilityHidden(true)
                .padding(.top, 3)
            VStack(alignment: .leading, spacing: 6) {
                HStack(alignment: .firstTextBaseline) {
                    Text(title).lineLimit(1)
                    Spacer(minLength: 12)
                    Text(amount)
                        .monospacedDigit()
                        .foregroundStyle(amountColor)
                        .multilineTextAlignment(.trailing)
                }
                HStack(alignment: .firstTextBaseline) {
                    WalletStatus(text: status, pending: pending, textStyle: .caption)
                    Spacer(minLength: 12)
                    if let time {
                        Text(time).font(.caption).monospacedDigit()
                    }
                }.foregroundStyle(WalletTheme.secondary)
            }
        }
        .padding(.vertical, 17)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

extension Entry {
    var activityAmountText: String {
        if isAwaitingIncomingPayment || isExpiredInvoice {
            guard amountSat > 0 else { return "Waiting for payment" }
            return WalletFormatting.sats(amountSat)
        }
        if isCredit, status == "pending" {
            return WalletFormatting.sats(amountSat)
        }
        let signedAmount = isCredit ? abs(amountSat) : -abs(amountSat)
        return WalletFormatting.sats(signedAmount, signed: true)
    }

    var activityAmountColor: Color {
        if isAwaitingIncomingPayment || isExpiredInvoice { return .secondary }
        if isCredit, status == "pending" { return .primary }
        return WalletTheme.foreground
    }
}

struct ExplorerValueRow: View {
    let label: String
    let value: String
    let destination: URL

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(label).foregroundStyle(.secondary)
                Spacer()
                CopyButton(value: value)
            }
            Link(destination: destination) {
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text(value)
                        .font(.system(.callout, design: .monospaced))
                        .multilineTextAlignment(.leading)
                    Spacer(minLength: 4)
                    Image(systemName: "arrow.up.right.square")
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .accessibilityElement(children: .contain)
    }
}

struct CopyButton: View {
    let value: String
    @State private var copied = false

    var body: some View {
        Button {
            UIPasteboard.general.string = value
            copied = true
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.4) { copied = false }
        } label: {
            Label(copied ? "Copied" : "Copy", systemImage: copied ? "checkmark" : "doc.on.doc")
        }
        .font(.caption.weight(.medium))
        .accessibilityLabel(copied ? "Copied" : "Copy to clipboard")
    }
}

struct ValueRow: View {
    let label: String
    let value: String
    var copyable = false

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(label).foregroundStyle(.secondary)
                Spacer()
                if copyable { CopyButton(value: value) }
            }
            Text(value)
                .font(.system(.callout, design: copyable ? .monospaced : .default))
                .textSelection(.enabled)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityElement(children: .combine)
    }
}
