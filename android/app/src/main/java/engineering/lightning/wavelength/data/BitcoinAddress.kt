package engineering.lightning.wavelength.data

import java.math.BigInteger
import java.security.MessageDigest

/** Result of checking a typed or pasted on-chain destination before Review. */
sealed class BitcoinAddressCheck {
  data object Valid : BitcoinAddressCheck()
  /** A well-formed address for a different Bitcoin network. */
  data class OtherNetwork(val address: String, val wallet: String) : BitcoinAddressCheck()
  data object Invalid : BitcoinAddressCheck()

  val message: String? get() = when (this) {
    Valid -> null
    is OtherNetwork -> "This is a $address address, but this wallet uses $wallet."
    Invalid -> "This isn’t a valid Bitcoin address or Lightning invoice."
  }
}

/**
 * Local checksum and network check for Bitcoin addresses (Base58Check, BIP-173 bech32 and
 * BIP-350 bech32m). The wallet still validates the address when it prepares the payment;
 * this only gives inline feedback.
 */
object BitcoinAddress {
  private enum class Family(val title: String) { MAINNET("Mainnet"), TEST("Testnet or Signet"), REGTEST("Regtest") }

  private fun family(network: WalletNetwork) = when (network) {
    WalletNetwork.MAINNET -> Family.MAINNET
    WalletNetwork.SIGNET, WalletNetwork.TESTNET -> Family.TEST
    WalletNetwork.REGTEST -> Family.REGTEST
  }

  fun check(address: String, network: WalletNetwork): BitcoinAddressCheck {
    val expected = family(network)
    segwitFamily(address)?.let {
      return if (it == expected) BitcoinAddressCheck.Valid else BitcoinAddressCheck.OtherNetwork(it.title, network.title)
    }
    val base58 = base58Family(address) ?: return BitcoinAddressCheck.Invalid
    // Base58 addresses can't tell Regtest from Testnet, so accept either there.
    return if (base58 == expected || (expected == Family.REGTEST && base58 == Family.TEST)) BitcoinAddressCheck.Valid
    else BitcoinAddressCheck.OtherNetwork(base58.title, network.title)
  }

  private const val BASE58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"

  private fun base58Family(address: String): Family? {
    if (address.length !in 25..35) return null
    var value = BigInteger.ZERO
    for (c in address) {
      val digit = BASE58.indexOf(c).takeIf { it >= 0 } ?: return null
      value = value.multiply(BigInteger.valueOf(58)).add(BigInteger.valueOf(digit.toLong()))
    }
    val body = value.toByteArray().dropWhile { it == 0.toByte() }
    val bytes = ByteArray(address.takeWhile { it == '1' }.length) + body.toByteArray()
    if (bytes.size != 25) return null
    val payload = bytes.copyOfRange(0, 21)
    val sha = MessageDigest.getInstance("SHA-256")
    val checksum = sha.digest(sha.digest(payload)).copyOfRange(0, 4)
    if (!checksum.contentEquals(bytes.copyOfRange(21, 25))) return null
    return when (payload[0].toInt() and 0xff) {
      0x00, 0x05 -> Family.MAINNET
      0x6f, 0xc4 -> Family.TEST
      else -> null
    }
  }

  private const val BECH32 = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
  private const val BECH32_CONST = 1
  private const val BECH32M_CONST = 0x2bc830a3

  private fun segwitFamily(address: String): Family? {
    if (address.length > 90 || (address != address.lowercase() && address != address.uppercase())) return null
    val lower = address.lowercase()
    val separator = lower.lastIndexOf('1')
    if (separator < 0) return null
    val hrp = lower.substring(0, separator)
    val family = when (hrp) {
      "bc" -> Family.MAINNET
      "tb" -> Family.TEST
      "bcrt" -> Family.REGTEST
      else -> return null
    }
    val data = lower.substring(separator + 1).map { BECH32.indexOf(it).takeIf { v -> v >= 0 } ?: return null }
    if (data.size < 7) return null
    val constant = polymod(hrpExpand(hrp) + data)
    if (constant != BECH32_CONST && constant != BECH32M_CONST) return null
    val version = data[0]
    val program = convertBits(data.subList(1, data.size - 6)) ?: return null
    if (version > 16 || program.size !in 2..40) return null
    if (version == 0) {
      if (constant != BECH32_CONST || (program.size != 20 && program.size != 32)) return null
    } else if (constant != BECH32M_CONST) return null
    return family
  }

  private fun hrpExpand(hrp: String): List<Int> =
    hrp.map { it.code shr 5 } + 0 + hrp.map { it.code and 31 }

  private fun polymod(values: List<Int>): Int {
    val generator = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
    var checksum = 1
    for (value in values) {
      val top = checksum ushr 25
      checksum = ((checksum and 0x1ffffff) shl 5) xor value
      for (bit in 0 until 5) if (((top shr bit) and 1) == 1) checksum = checksum xor generator[bit]
    }
    return checksum
  }

  /** Regroups 5-bit words into bytes, rejecting non-zero or oversized padding. */
  private fun convertBits(data: List<Int>): List<Int>? {
    var accumulator = 0
    var bits = 0
    val result = mutableListOf<Int>()
    for (value in data) {
      accumulator = ((accumulator shl 5) or value) and 0xfff
      bits += 5
      while (bits >= 8) {
        bits -= 8
        result += (accumulator shr bits) and 0xff
      }
    }
    if (bits >= 5 || ((accumulator shl (8 - bits)) and 0xff) != 0) return null
    return result
  }
}
