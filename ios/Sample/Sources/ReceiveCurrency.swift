import Foundation

/// Units supported by the Lightning receive amount editor.
enum ReceiveCurrency: String, CaseIterable, Identifiable, Codable, Sendable {
    case sats = "sats"
    case usd = "USD"
    case eur = "EUR"
    case gbp = "GBP"
    case aud = "AUD"
    case brl = "BRL"
    case cad = "CAD"
    case chf = "CHF"
    case cny = "CNY"
    case czk = "CZK"
    case dkk = "DKK"
    case hkd = "HKD"
    case huf = "HUF"
    case inr = "INR"
    case jpy = "JPY"
    case krw = "KRW"
    case mxn = "MXN"
    case nok = "NOK"
    case nzd = "NZD"
    case pln = "PLN"
    case sek = "SEK"
    case sgd = "SGD"
    case thb = "THB"
    case `try` = "TRY"
    case zar = "ZAR"

    var id: String { rawValue }

    /// Maximum fractional digits for the receive editor.
    var fractionDigits: Int {
        switch self {
        case .sats, .jpy, .krw: return 0
        default: return 2
        }
    }

    /// Speak the localized currency name for the amount field.
    func name(locale: Locale) -> String {
        if self == .sats { return "Satoshis" }
        return locale.localizedString(forCurrencyCode: rawValue) ?? rawValue
    }

    /// Parse a localized amount without accepting partial numbers or grouping.
    func fiatAmount(_ text: String, locale: Locale) -> ReceiveFiatAmount? {
        guard self != .sats, text.count <= 20 else { return nil }
        let separator = locale.decimalSeparator ?? "."
        let parts = text.components(separatedBy: separator)
        guard parts.count == 1 ||
                (parts.count == 2 && fractionDigits > 0 && parts[1].count <= fractionDigits) else {
            return nil
        }

        var normalized = ""
        for character in parts.joined(separator: ".") {
            if character == "." {
                normalized.append(".")
            } else if character.unicodeScalars.allSatisfy(CharacterSet.decimalDigits.contains),
                      let digit = character.wholeNumberValue {
                normalized += String(digit)
            } else {
                return nil
            }
        }
        // Only the locale's separator can introduce a decimal point.
        guard normalized.filter({ $0 == "." }).count == parts.count - 1,
              let value = Decimal(string: normalized, locale: Locale(identifier: "en_US_POSIX")),
              value > 0 else { return nil }
        return ReceiveFiatAmount(value: value, currency: self)
    }
}

/// The app-wide source for optional reference exchange rates.
enum ExchangeRateProvider: String, CaseIterable, Identifiable {
    case yadio = "Yadio"
    case off = "Off"

    var id: String { rawValue }

    /// Disabling the rate feed preserves the saved preference for later use.
    func receiveCurrency(preferred: ReceiveCurrency) -> ReceiveCurrency {
        self == .off ? .sats : preferred
    }
}

/// The fiat amount entered for a fixed-sat invoice, displayed at creation value.
struct ReceiveFiatAmount: Codable, Equatable, Sendable {
    let value: Decimal
    let currency: ReceiveCurrency

    /// Use localized numbers and an unambiguous three-letter currency code.
    func formatted(locale: Locale) -> String {
        value.formatted(.currency(code: currency.rawValue).presentation(.isoCode).locale(locale))
    }

    /// Round once, to the nearest whole sat, before calling the wallet.
    func satoshis(at price: Decimal) -> Int64? {
        guard price > 0 else { return nil }
        var satoshis = value * 100_000_000 / price
        var rounded = Decimal()
        NSDecimalRound(&rounded, &satoshis, 0, .plain)
        guard !rounded.isNaN, rounded >= 1, rounded <= Decimal(Int64.max) else { return nil }
        return NSDecimalNumber(decimal: rounded).int64Value
    }
}

/// One Yadio response. Its timestamp is expressed in milliseconds since epoch.
struct YadioRateTable: Decodable, Sendable {
    private let timestamp: Int64
    private let base: String
    private let rates: [String: Decimal]

    private enum CodingKeys: String, CodingKey {
        case timestamp, base
        case rates = "BTC"
    }

    /// Bound the age of the source data independently of the local cache.
    func isFresh(at now: Date) -> Bool {
        guard base == "BTC" else { return false }
        let age = now.timeIntervalSince1970 - Double(timestamp) / 1_000
        return (-60...300).contains(age)
    }

    /// Return a usable quote only for the requested currency.
    func price(for currency: ReceiveCurrency) -> Decimal? {
        guard let price = rates[currency.rawValue], price > 0 else { return nil }
        return price
    }

    /// Convert using the price for this amount's own currency.
    func satoshis(for amount: ReceiveFiatAmount) -> Int64? {
        price(for: amount.currency).flatMap { amount.satoshis(at: $0) }
    }
}

/// Cache the small public rate table in memory. Lookups never send wallet data.
actor YadioRates {
    static let shared = YadioRates()
    static let attributionURL = URL(string: "https://yadio.io")!
    private static let endpoint = URL(string: "https://api.yadio.io/exrates/BTC")!
    private var cached: (table: YadioRateTable, fetchedAt: Date)?

    func table() async throws -> YadioRateTable {
        let now = Date()
        if let cached, cached.table.isFresh(at: now), now.timeIntervalSince(cached.fetchedAt) < 120 {
            return cached.table
        }

        let request = URLRequest(url: Self.endpoint, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 8)
        let (data, response) = try await URLSession.shared.data(for: request)
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        let table = try JSONDecoder().decode(YadioRateTable.self, from: data)
        let fetchedAt = Date()
        guard table.isFresh(at: fetchedAt) else { throw URLError(.badServerResponse) }
        cached = (table, fetchedAt)
        return table
    }
}
