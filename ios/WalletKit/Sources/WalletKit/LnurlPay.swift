import Foundation

/// A verified callback is still only an invoice. Send owns approval and dispatch.
public enum LnurlPay {
    /// An in-memory offer with whole-satoshi limits and opaque callback data.
    public struct Terms: Decodable, Sendable {
        /// Plain-text metadata supplied by the merchant.
        public let description: String
        /// Smallest whole-satoshi payment the merchant accepts.
        public let min: Int64
        /// Largest whole-satoshi payment the merchant accepts.
        public let max: Int64
        fileprivate let token: String
    }

    private struct Request: Encodable, Sendable {
        let action: String
        let link: String
        var token: String?
        var amount: Int64?
        var network: String?
    }
    private struct Merchant: Decodable, Sendable { let domain: String }
    private struct Payment: Decodable, Sendable { let invoice: String }

    /// Keep merchant requests off the UI and wallet lifecycle queues.
    private static func call<T: Decodable & Sendable>(_ request: Request) async throws -> T {
        try await Task.detached {
            let data = try Bindings.lnurlPay(JSONEncoder().encode(request))
            return try JSONDecoder().decode(T.self, from: data)
        }.value
    }

    /// Decode the domain locally, before disclosing the device IP address.
    public static func domain(_ link: String) async throws -> String {
        let host: Merchant = try await call(Request(action: "inspect", link: link))
        return host.domain
    }

    /// Fetch terms after approval to contact this merchant.
    public static func fetch(_ link: String) async throws -> Terms {
        try await call(Request(action: "fetch", link: link))
    }

    /// Return a signed invoice with the chosen amount and original metadata hash.
    public static func invoice(_ link: String, terms: Terms, amount: Int64, network: WalletNetwork) async throws -> String {
        let payment: Payment = try await call(Request(action: "invoice", link: link,
            token: terms.token, amount: amount, network: network.rawValue))
        return payment.invoice
    }
}
