import XCTest
import WalletKit
@testable import Wavelength

final class PaymentLinkTests: XCTestCase {
    private func parse(_ raw: String) throws -> PaymentLink.Request {
        try PaymentLink(url: XCTUnwrap(URL(string: raw))).request(network: .signet)
    }

    func testLocalMerchantInspection() async throws {
        for raw in ["lnurlp://SHOP.example/pay", "wavelength:lnurlp://shop.example/pay"] {
            XCTAssertTrue(PaymentLink.isLNURL(raw))
            let host = try await LnurlPay.domain(raw)
            XCTAssertEqual(host, "shop.example")
        }
        XCTAssertTrue(PaymentLink.isLNURL("lightning:LNURL1EXAMPLE"))
        XCTAssertFalse(PaymentLink.isLNURL("lightning:lntbs1invoice"))
        do {
            _ = try await LnurlPay.domain("lnurlp://127.0.0.1/pay")
            XCTFail("Accepted an IP literal")
        } catch { }
    }

    func testExactAmountsAndPreferredInvoice() throws {
        let address = "mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn"
        XCTAssertEqual(try parse("bitcoin:\(address)?amount=0.00000001").amount, 1)
        let combined = try parse("bitcoin:\(address)?amount=1.12&lightning=lntbs1fixture")
        XCTAssertEqual(combined.amount, 112_000_000)
        XCTAssertEqual(combined.destination, "lntbs1fixture")
        XCTAssertTrue(combined.lightning)
        XCTAssertEqual(try parse("wavelength:lightning:lntbs1fixture"), try parse("LIGHTNING://lntbs1fixture"))
    }

    func testRefusesAmbiguousOrUnsupportedTerms() {
        for query in ["amount=0", "amount=1e2", "amount=0.000000001", "amount=1&Amount=1", "req-extra=x",
                      "lightning=lntbs1b", "amount=21000000.1"] {
            XCTAssertThrowsError(try parse("bitcoin:?lightning=lntbs1a&" + query))
        }
        XCTAssertThrowsError(try parse("bitcoin:1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa"))
        XCTAssertThrowsError(try parse("wavelength:https://example.org"))
    }
}
