package engineering.lightning.wavelength

import engineering.lightning.wavelength.data.*
import org.junit.Assert.*
import org.junit.Test

class BitcoinAddressTest {
  @Test fun acceptsAddressesForTheWalletNetwork() {
    listOf(
      "BC1QW508D6QEJXTDG4Y5R3ZARVARY0C5XW7KV8F3T4",
      "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0",
      "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa",
      "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy",
    ).forEach { assertEquals(it, BitcoinAddressCheck.Valid, BitcoinAddress.check(it, WalletNetwork.MAINNET)) }
    listOf(
      "tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7",
      "tb1pqqqqp399et2xygdj5xreqhjjvcmzhxw4aywxecjdzew6hylgvsesf3hn0c",
      "mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn",
      "2MzQwSSnBHWHqSAqtTVQ6v47XtaisrJa1Vc",
    ).forEach {
      assertEquals(it, BitcoinAddressCheck.Valid, BitcoinAddress.check(it, WalletNetwork.SIGNET))
      assertEquals(it, BitcoinAddressCheck.Valid, BitcoinAddress.check(it, WalletNetwork.TESTNET))
    }
    listOf(
      "bcrt1qqqqsyqcyq5rqwzqfpg9scrgwpugpzysnard0ew",
      "bcrt1pqqqsyqcyq5rqwzqfpg9scrgwpugpzysnzs23v9ccrydpk8qarc0sj9hjuh",
      "mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn",
    ).forEach { assertEquals(it, BitcoinAddressCheck.Valid, BitcoinAddress.check(it, WalletNetwork.REGTEST)) }
  }

  @Test fun namesTheAddressNetworkWhenItDiffers() {
    assertEquals(BitcoinAddressCheck.OtherNetwork("Mainnet", "Signet"),
      BitcoinAddress.check("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0", WalletNetwork.SIGNET))
    assertEquals(BitcoinAddressCheck.OtherNetwork("Testnet or Signet", "Mainnet"),
      BitcoinAddress.check("mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn", WalletNetwork.MAINNET))
    assertEquals(BitcoinAddressCheck.OtherNetwork("Regtest", "Signet"),
      BitcoinAddress.check("bcrt1qqqqsyqcyq5rqwzqfpg9scrgwpugpzysnard0ew", WalletNetwork.SIGNET))
    assertEquals("This is a Mainnet address, but this wallet uses Signet.",
      BitcoinAddressCheck.OtherNetwork("Mainnet", "Signet").message)
  }

  @Test fun rejectsMalformedAddresses() {
    // BIP-173/BIP-350 invalid vectors, a mistyped Base58 address and plain text.
    listOf(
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
    ).forEach { assertEquals(it, BitcoinAddressCheck.Invalid, BitcoinAddress.check(it, WalletNetwork.MAINNET)) }
    assertEquals("This isn’t a valid Bitcoin address or Lightning invoice.", BitcoinAddressCheck.Invalid.message)
    assertNull(BitcoinAddressCheck.Valid.message)
  }
}
