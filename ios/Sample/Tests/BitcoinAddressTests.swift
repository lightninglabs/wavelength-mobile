import XCTest
import WalletKit
@testable import Wavelength

final class BitcoinAddressTests: XCTestCase {
    func testAcceptsAddressesForTheWalletNetwork() {
        let mainnet = [
            "BC1QW508D6QEJXTDG4Y5R3ZARVARY0C5XW7KV8F3T4",
            "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0",
            "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa",
            "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy",
        ]
        let test = [
            "tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7",
            "tb1pqqqqp399et2xygdj5xreqhjjvcmzhxw4aywxecjdzew6hylgvsesf3hn0c",
            "mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn",
            "2MzQwSSnBHWHqSAqtTVQ6v47XtaisrJa1Vc",
        ]
        let regtest = [
            "bcrt1qqqqsyqcyq5rqwzqfpg9scrgwpugpzysnard0ew",
            "bcrt1pqqqsyqcyq5rqwzqfpg9scrgwpugpzysnzs23v9ccrydpk8qarc0sj9hjuh",
            "mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn",
        ]
        mainnet.forEach { XCTAssertEqual(BitcoinAddress.check($0, network: .mainnet), .valid, $0) }
        test.forEach {
            XCTAssertEqual(BitcoinAddress.check($0, network: .signet), .valid, $0)
            XCTAssertEqual(BitcoinAddress.check($0, network: .testnet), .valid, $0)
        }
        regtest.forEach { XCTAssertEqual(BitcoinAddress.check($0, network: .regtest), .valid, $0) }
    }

    func testNamesTheAddressNetworkWhenItDiffers() {
        XCTAssertEqual(
            BitcoinAddress.check("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0", network: .signet),
            .otherNetwork(address: "Mainnet", wallet: WalletNetwork.signet.title)
        )
        XCTAssertEqual(
            BitcoinAddress.check("mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn", network: .mainnet),
            .otherNetwork(address: "Testnet or Signet", wallet: WalletNetwork.mainnet.title)
        )
        XCTAssertEqual(
            BitcoinAddress.check("bcrt1qqqqsyqcyq5rqwzqfpg9scrgwpugpzysnard0ew", network: .signet),
            .otherNetwork(address: "Regtest", wallet: WalletNetwork.signet.title)
        )
    }

    func testRejectsMalformedAddresses() {
        // BIP-173/BIP-350 invalid vectors, a mistyped Base58 address and plain text.
        let invalid = [
            "tc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vq5zuyut",
            "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqh2y7hd",
            "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kemeawh",
            "bc1p38j9r5y49hruaue7wxjce0updqjuyyx0kh56v8s25huc6995vvpql3jow4",
            "bc1pw5dgrnzv",
            "BC1QR508D6QEJXTDG4Y5R3ZARVARYV98GJ9P",
            "tb1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vq47Zagq",
            "tb1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vpggkg4j",
            "bc1gmk9yu",
            "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNb",
            "tb1ptest",
            "hello",
        ]
        for address in invalid {
            let check = BitcoinAddress.check(address, network: .mainnet)
            XCTAssertEqual(check, .invalid, address)
            XCTAssertEqual(check.message, "This isn’t a valid Bitcoin address or Lightning invoice.")
        }
        XCTAssertNil(BitcoinAddressCheck.valid.message)
    }
}
