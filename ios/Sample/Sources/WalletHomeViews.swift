import SwiftUI

struct WalletShellView: View {
    var body: some View {
        NavigationView { WalletDashboardView() }
            .navigationViewStyle(.stack)
    }
}

private enum WalletSheet: String, Identifiable {
    case send, receive
    var id: String { rawValue }
}

private struct WalletDashboardView: View {
    @EnvironmentObject private var store: WalletStore
    @State private var sheet: WalletSheet?
    @State private var showsRefresh = false
    @State private var showsRefreshActivity = false
    @State private var showsPureLightning = false
    @State private var showsPureLightningOffer = false

    private var pureLightningRow: PureLightning.HomeRow? {
        store.pureLightning.homeRow(balance: store.balance)
    }

    var body: some View {
        WalletPage(onBottomPull: store.pullForOlderActivity,
                   activityPosition: Binding(get: { store.homeActivityAnchor }, set: { store.homeActivityAnchor = $0 })) {
            VStack(alignment: .leading, spacing: 12) {
                Text("Balance").foregroundStyle(WalletTheme.secondary)
                if let balance = store.balance {
                    WalletAmount(amount: balance.totalSat)
                        .accessibilityIdentifier("wallet.balance")
                    if balance.pendingSat > 0 {
                        Text("\(WalletFormatting.sats(balance.pendingSat)) pending")
                            .font(.subheadline)
                            .foregroundStyle(WalletTheme.secondary)
                            .accessibilityIdentifier("wallet.balance.pending")
                    }
                    if let note = store.pureLightning.balanceNote(balance: balance) {
                        Text(note).font(.subheadline).foregroundStyle(WalletTheme.secondary)
                            .accessibilityIdentifier("wallet.balance.note")
                    }
                } else {
                    WalletLoadingIndicator(label: "Loading balance")
                        .frame(height: 58)
                }
            }
            .padding(.top, 12)
            HStack(spacing: 12) {
                Button { sheet = .send } label: {
                    Label("Send", systemImage: "arrow.up.right")
                }
                .buttonStyle(WalletButtonStyle())
                .disabled(!store.isReady)
                .accessibilityIdentifier("wallet.send")
                Button { sheet = .receive } label: {
                    Label("Receive", systemImage: "arrow.down.left")
                }
                .buttonStyle(WalletButtonStyle(secondary: true))
                .disabled(!store.isReady)
                .accessibilityIdentifier("wallet.receive")
            }
            if let balance = store.balance,
               (balance.creditAvailableSat ?? 0) > 0 || (balance.creditReservedSat ?? 0) > 0 {
                VStack(spacing: 16) {
                    WalletDivider()
                    NavigationLink(destination: CreditBalanceView()) {
                        HStack {
                            VStack(alignment: .leading, spacing: 4) {
                                Text("Credit")
                                Text("Provider-held").font(.caption).foregroundStyle(WalletTheme.secondary)
                            }
                            Spacer()
                            Text(WalletFormatting.sats(balance.creditAvailableSat ?? 0)).monospacedDigit()
                        }.contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("wallet.credit")
                    WalletDivider()
                }
            }
            if store.isSyncing {
                WalletStatus(text: "Connecting", pending: true)
                    .foregroundStyle(WalletTheme.secondary)
            }
            if store.recoverableAmountSat > 0 {
                Button { showsRefresh = true } label: {
                    HStack {
                        Text("Recovery available")
                        Spacer()
                        Text(WalletFormatting.sats(store.recoverableAmountSat))
                        Image(systemName: "chevron.right").font(.caption)
                    }.contentShape(Rectangle())
                }.buttonStyle(.plain)
            }
            if store.pureLightning.showsOffer(balance: store.balance) {
                PureLightningOffer(learnMore: { showsPureLightningOffer = true },
                                   dismiss: store.dismissPureLightningOffer)
            }
            if case .movingOnChain = pureLightningRow {
                WalletNotice(title: "Part of your balance is moving on-chain",
                             message: "It wasn’t refreshed in time. This can take a few days. Open Wavelength now and then so it can finish.") {
                    Button("Details") { showsPureLightning = true }
                }
            }
            VStack(alignment: .leading, spacing: 4) {
                Text("Activity").font(.title2.weight(.medium)).padding(.bottom, 8)
                    .accessibilityAddTraits(.isHeader)
                if let row = pureLightningRow {
                    Button { showsPureLightning = true } label: { PureLightningHomeRow(row: row) }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("wallet.pureLightning")
                    WalletDivider()
                }
                if let refresh = store.pinnedRefresh {
                    Button { showsRefreshActivity = true } label: {
                        HStack(alignment: .top, spacing: 14) {
                            Image(systemName: "arrow.triangle.2.circlepath").frame(width: 24).padding(.top, 3)
                            VStack(alignment: .leading, spacing: 6) {
                                HStack {
                                    Text("Refresh")
                                    Spacer()
                                    if refresh.amountSat > 0 { Text(WalletFormatting.sats(refresh.amountSat)) }
                                }
                                WalletStatus(text: refresh.status, pending: refresh.status == "In progress")
                                    .foregroundStyle(WalletTheme.secondary)
                            }
                        }.padding(.vertical, 17).contentShape(Rectangle())
                    }.buttonStyle(.plain)
                    WalletDivider()
                }

                ActivityHistoryRows(showsEmpty: store.pinnedRefresh == nil)
            }
        }
        .background {
            Group {
                NavigationLink(destination: RefreshWalletView(), isActive: $showsRefresh) { EmptyView() }
                NavigationLink(destination: RefreshWalletView(showsRefreshReceipt: true),
                               isActive: $showsRefreshActivity) { EmptyView() }
                NavigationLink(destination: PureLightningView(), isActive: $showsPureLightning) { EmptyView() }
            }.hidden()
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                WavelengthWordmark()
            }
            ToolbarItem(placement: .navigationBarTrailing) {
                NavigationLink(destination: SettingsView()) {
                    Image(systemName: "gearshape").foregroundStyle(WalletTheme.foreground)
                }
                .accessibilityLabel("Settings")
                .accessibilityIdentifier("wallet.settings")
            }
        }
        .refreshable { await store.refresh() }
        .sheet(item: $sheet) { destination in
            switch destination {
            case .send: SendView().environmentObject(store)
            case .receive: ReceiveView().environmentObject(store)
            }
        }
        .sheet(isPresented: $showsPureLightningOffer) {
            NavigationView {
                PureLightningView(onClose: { showsPureLightningOffer = false })
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Close") { showsPureLightningOffer = false }
                        }
                    }
            }
            .navigationViewStyle(.stack)
            .environmentObject(store)
        }
    }
}

/// Shows the provider-held balance and credit reserved by in-flight payments.
private struct CreditBalanceView: View {
    @EnvironmentObject private var store: WalletStore

    var body: some View {
        WalletPage {
            WalletAmount(amount: store.balance?.creditAvailableSat ?? 0)
            Text("Available provider-held credit").foregroundStyle(WalletTheme.secondary)
            if let reserved = store.balance?.creditReservedSat, reserved > 0 {
                ValueRow(label: "Reserved", value: WalletFormatting.sats(reserved))
            }
        }
        .navigationTitle("Credit")
        .navigationBarTitleDisplayMode(.inline)
    }
}
