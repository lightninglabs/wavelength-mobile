import SwiftUI
import WalletKit

/// No merchant traffic until Continue. A separate hold confirms the quoted invoice.
struct LnurlCheckout: View {
    @Environment(\.dismiss) private var dismiss
    let link: String
    let network: WalletNetwork
    let onInvoice: (String, String) -> Void
    @State private var host: String?
    @State private var terms: LnurlPay.Terms?
    @State private var input = ""
    @State private var loading = false
    @State private var failed = false

    private var amount: Int64? {
        guard let terms else { return nil }
        if terms.min == terms.max { return terms.min }
        guard let value = SendAmount.satoshis(input),
              (terms.min...terms.max).contains(value) else { return nil }
        return value
    }

    var body: some View {
        WalletPage {
            if failed {
                Text("Couldn’t verify this Lightning request. Ask for a new link.")
            } else if let host {
                Text(host).font(.title2.weight(.medium))
                if let terms {
                    Text(terms.description)
                    if terms.min == terms.max {
                        WalletAmount(amount: terms.min)
                    } else {
                        TextField("Amount in sats", text: $input).keyboardType(.numberPad).font(.title)
                        Text("\(WalletFormatting.sats(terms.min)) – \(WalletFormatting.sats(terms.max))")
                            .foregroundStyle(WalletTheme.secondary)
                    }
                } else {
                    Text("Connect to this site for payment details? It will see your IP address.")
                }
                if loading { ProgressView("Checking request") }
                else {
                    Button(terms == nil ? "Continue" : "Review") { advance(host) }
                        .buttonStyle(WalletButtonStyle()).disabled(terms != nil && amount == nil)
                }
            } else { ProgressView("Reading link") }
            Button("Close") { dismiss() }
        }
        .task {
            do { host = try await LnurlPay.domain(link) }
            catch { failed = true }
        }
    }

    /// Bind the callback result to the displayed offer before handing it to Send.
    private func advance(_ host: String) {
        guard !loading else { return }
        loading = true
        Task {
            defer { loading = false }
            do {
                if let terms, let amount {
                    let invoice = try await LnurlPay.invoice(link, terms: terms, amount: amount, network: network)
                    onInvoice(invoice, host)
                } else { terms = try await LnurlPay.fetch(link) }
            } catch { failed = true }
        }
    }
}
