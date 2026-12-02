import Foundation
import XCTest
@testable import Wavelength

final class ReceiveCurrencyTests: XCTestCase {
    func testFiatAmountUsesLocaleAndRejectsPartialInput() throws {
        let hungarian = Locale(identifier: "hu_HU")
        let amount = try XCTUnwrap(ReceiveCurrency.huf.fiatAmount("25,40", locale: hungarian))
        XCTAssertEqual(amount.value, Decimal(254) / 10)
        XCTAssertEqual(amount.currency, .huf)
        XCTAssertNil(ReceiveCurrency.huf.fiatAmount("25.40", locale: hungarian))
        XCTAssertNil(ReceiveCurrency.huf.fiatAmount("25,401", locale: hungarian))
        XCTAssertNil(ReceiveCurrency.huf.fiatAmount("25,40z", locale: hungarian))
        XCTAssertNil(ReceiveCurrency.huf.fiatAmount("-25", locale: hungarian))
        XCTAssertNil(ReceiveCurrency.sats.fiatAmount("25", locale: hungarian))
    }

    func testWholeUnitCurrenciesAndISOCodeFormatting() throws {
        let locale = Locale(identifier: "en_US")
        let yen = try XCTUnwrap(ReceiveCurrency.jpy.fiatAmount("2500", locale: locale))
        XCTAssertEqual(yen.value, 2500)
        XCTAssertTrue(yen.formatted(locale: locale).contains("JPY"))
        XCTAssertNil(ReceiveCurrency.jpy.fiatAmount("2500.5", locale: locale))
        XCTAssertNil(ReceiveCurrency.krw.fiatAmount("2500.5", locale: locale))

        let dollars = try XCTUnwrap(ReceiveCurrency.cad.fiatAmount("25.50", locale: locale))
        XCTAssertTrue(dollars.formatted(locale: locale).contains("CAD"))
    }

    func testSatoshiConversionRoundsAndBoundsAmount() throws {
        let amount = ReceiveFiatAmount(value: 25, currency: .usd)
        XCTAssertEqual(amount.satoshis(at: 100_000), 25_000)
        XCTAssertEqual(amount.satoshis(at: 99_999), 25_000)

        let halfSat = ReceiveFiatAmount(value: Decimal(1) / 100, currency: .usd)
        XCTAssertEqual(halfSat.satoshis(at: 2_000_000), 1)
        XCTAssertNil(halfSat.satoshis(at: 2_000_001))
        XCTAssertNil(amount.satoshis(at: 0))
        XCTAssertNil(ReceiveFiatAmount(value: Decimal(Int64.max), currency: .usd).satoshis(at: 1))
    }

    func testYadioUsesMatchingCurrencyAndRejectsOldQuotes() throws {
        let table = try JSONDecoder().decode(YadioRateTable.self, from: Data("""
        {"base":"BTC","timestamp":1700000000000,"BTC":{"USD":100000,"EUR":80000,"HUF":0}}
        """.utf8))
        let timestamp = Date(timeIntervalSince1970: 1_700_000_000)

        XCTAssertTrue(table.isFresh(at: timestamp.addingTimeInterval(299)))
        XCTAssertFalse(table.isFresh(at: timestamp.addingTimeInterval(301)))
        XCTAssertFalse(table.isFresh(at: timestamp.addingTimeInterval(-61)))

        XCTAssertEqual(table.satoshis(for: ReceiveFiatAmount(value: 25, currency: .usd)), 25_000)
        XCTAssertEqual(table.satoshis(for: ReceiveFiatAmount(value: 25, currency: .eur)), 31_250)
        XCTAssertNil(table.price(for: .gbp))
        XCTAssertNil(table.price(for: .huf))
    }

    func testReceiveJournalReadsLegacyRequestsAndPreservesFiatMetadata() throws {
        let legacy = Data("""
        {"requestID":"request","amountSat":25000,"memo":"","network":"signet"}
        """.utf8)
        var pending = try JSONDecoder().decode(PendingReceive.self, from: legacy)
        XCTAssertNil(pending.fiatAmount)

        pending.fiatAmount = ReceiveFiatAmount(value: 25, currency: .usd)
        let data = try JSONEncoder().encode(pending)
        XCTAssertEqual(try JSONDecoder().decode(PendingReceive.self, from: data), pending)
    }
}
