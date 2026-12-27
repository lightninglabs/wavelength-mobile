import SwiftUI
import WalletKit

/// Untrusted handoff. No wallet, fee or return URL can be selected by the caller.
struct PaymentLink: Identifiable {
    let id = UUID()
    let url: URL

    /// Classification only. The shared binding validates the entire URL.
    static func isLNURL(_ raw: String) -> Bool {
        var payload = raw.lowercased()
        for prefix in ["wavelength:", "lightning:"] where payload.hasPrefix(prefix) {
            payload.removeFirst(prefix.count)
            if payload.hasPrefix("//") { payload.removeFirst(2) }
        }
        return payload.hasPrefix("lnurl1") || payload.hasPrefix("lnurlp:")
    }

    struct Request: Equatable {
        let destination: String
        let amount: Int64?
        let lightning: Bool
    }

    /// Parse Bitcoin amounts as integer sats without floating-point rounding.
    func request(network: WalletNetwork) throws -> Request {
        let invalid = WalletActionError(message: "Check the payment link and wallet network.")
        var raw = url.absoluteString
        guard raw.utf8.count <= 8192, !raw.contains("#") else { throw invalid }
        if url.scheme?.lowercased() == "wavelength" {
            raw = String(raw.dropFirst("wavelength:".count))
            if raw.hasPrefix("//") { raw.removeFirst(2) }
            if raw.lowercased().hasPrefix("ln") { raw = "lightning:" + raw }
        }
        if raw.lowercased().hasPrefix("lightning:") {
            let invoice = PaymentRequestParser.normalizedDestination(from: raw)
            guard invoice.lowercased().hasPrefix("ln") else { throw invalid }
            return Request(destination: invoice, amount: nil, lightning: true)
        }
        guard raw.lowercased().hasPrefix("bitcoin:"),
              let components = URLComponents(string: raw) else { throw invalid }
        var amount: Int64?
        var invoice: String?
        for item in components.queryItems ?? [] {
            switch item.name.lowercased() {
            case "amount":
                guard amount == nil, let value = item.value,
                      value.range(of: #"^[0-9]{1,8}(\.[0-9]{1,8})?\z"#, options: .regularExpression) != nil
                else { throw invalid }
                let parts = value.components(separatedBy: ".")
                let fraction = parts.count == 2 ? parts[1] : ""
                let digits = parts[0] + (fraction + "00000000").prefix(8)
                guard let sats = SendAmount.satoshis(String(digits)) else { throw invalid }
                amount = sats
            case "lightning":
                guard invoice == nil, let value = item.value else { throw invalid }
                let bolt = PaymentRequestParser.normalizedDestination(from: value)
                guard bolt.lowercased().hasPrefix("ln") else { throw invalid }
                invoice = bolt
            case let name where name.hasPrefix("req-"): throw invalid
            default: continue
            }
        }
        if let invoice { return Request(destination: invoice, amount: amount, lightning: true) }
        let address = PaymentRequestParser.normalizedDestination(from: raw)
        guard BitcoinAddress.check(address, network: network) == .valid else { throw invalid }
        return Request(destination: address, amount: amount, lightning: false)
    }
}

/// Resolve links only after unlock, using the same payment journal as Send.
struct PaymentLinkView: View {
    @EnvironmentObject private var store: WalletStore
    @Environment(\.dismiss) private var dismiss
    let link: PaymentLink
    @State private var destination: String?
    @State private var prepared: PrepareSendResult?
    @State private var failure: String?
    @State private var merchant: String?
    @State private var verified: String?

    private var needsOffer: Bool {
        verified == nil && PaymentLink.isLNURL(link.url.absoluteString)
    }

    /// Check wallet state before offering to contact a merchant.
    private var blockedReason: String? {
        if store.pendingDispatch != nil { return "Check the previous payment in Activity first." }
        return failure
    }

    var body: some View {
        Group {
            if let destination {
                SendView(destination: destination, prepared: prepared, merchant: merchant)
            } else if needsOffer, store.isReady, blockedReason == nil {
                LnurlCheckout(link: link.url.absoluteString, network: store.network) { invoice, host in
                    merchant = host
                    verified = invoice
                }
            } else {
                VStack(spacing: 24) {
                    if let blockedReason { Text(blockedReason) }
                    else { ProgressView("Checking payment") }
                    Button("Close") { dismiss() }
                }.padding(24)
            }
        }
        .task(id: store.isReady && !needsOffer) {
            guard store.isReady, !needsOffer, destination == nil, failure == nil else { return }
            do {
                guard store.pendingDispatch == nil else {
                    throw WalletActionError(message: "Check the previous payment in Activity first.")
                }
                let request = try verified.map {
                    PaymentLink.Request(destination: $0, amount: nil, lightning: true)
                } ?? link.request(network: store.network)
                var amount = request.amount
                if request.lightning {
                    let invoice = try await store.decodeInvoice(request.destination)
                    guard amount == nil || amount == invoice.amountSat else {
                        throw WalletActionError(message: "The Bitcoin and Lightning amounts don’t match.")
                    }
                    amount = invoice.amountSat
                }
                try Task.checkCancellation()
                if let amount {
                    let quote = try await store.prepareSend(destination: request.destination,
                        amountSat: request.lightning ? 0 : amount, note: "", maxFeeSat: 0)
                    try Task.checkCancellation()
                    guard quote.amountSat == amount else {
                        throw WalletActionError(message: "The payment amount changed. Request a new link.")
                    }
                    prepared = quote
                }
                destination = request.destination
            } catch {
                if !Task.isCancelled { failure = PaymentFailure.message(error.walletMessage) }
            }
        }
    }
}

/// Keep taps and interrupted presses inert. VoiceOver gets an explicit confirmation.
private struct CheckoutHoldLabel: View {
    let pressing: Bool

    var body: some View {
        Text("Hold to pay").font(.headline).frame(maxWidth: .infinity, minHeight: 56)
            .foregroundStyle(WalletTheme.actionText).background(WalletTheme.action)
            .overlay(alignment: .leading) {
                GeometryReader { proxy in
                    WalletTheme.actionText.opacity(0.16).frame(width: pressing ? proxy.size.width : 0)
                        .animation(pressing ? .linear(duration: 0.85) : .default, value: pressing)
                }
            }.clipShape(RoundedRectangle(cornerRadius: 18))
    }
}

struct HoldToPay: View {
    let perform: () -> Void
    @State private var pressing = false
    @State private var confirming = false

    var body: some View {
        CheckoutHoldLabel(pressing: pressing)
            .contentShape(Rectangle())
            .onLongPressGesture(minimumDuration: 0.85, perform: perform, onPressingChanged: { pressing = $0 })
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("Hold to pay")
            .accessibilityIdentifier("checkout.pay")
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { confirming = true }
            .confirmationDialog("Confirm payment?", isPresented: $confirming, titleVisibility: .visible) {
                Button("Pay", action: perform)
            }
    }
}
