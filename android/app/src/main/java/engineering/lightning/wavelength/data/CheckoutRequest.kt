package engineering.lightning.wavelength.data

import engineering.lightning.wavewalletdk.client.InvoiceDetails

/** A browser can supply a destination, never a fee policy or a send intent. */
internal data class CheckoutRequest(val destination: SendDestination, val amount: Long?) {
  companion object {
    suspend fun resolve(
      link: String,
      network: WalletNetwork,
      decode: suspend (String, String) -> InvoiceDetails,
    ): CheckoutRequest {
      require(link.length in 1..8192 && '#' !in link) { "Invalid payment link." }
      val specific = link.startsWith("wavelength:", true)
      val payload = if (specific) link.substringAfter(':').removePrefix("//") else link
      require(payload.startsWith("bitcoin:", true) || payload.startsWith("lightning:", true) ||
        (specific && payload.startsWith("ln", true))) { "Unsupported payment link." }

      val destination = SendDestination.parse(payload, checkCombinedAmount = true)
      if (!destination.lightning) {
        require(BitcoinAddress.check(destination.value, network) == BitcoinAddressCheck.Valid)
        return CheckoutRequest(destination, destination.requestedSat)
      }

      require(network.acceptsInvoice(destination.value)) { "Use a ${network.title} Lightning invoice." }
      val details = decode(destination.value, network.wire)
      val requested = destination.requestedSat
      require(requested == null || requested == details.amountSat) {
        "The Bitcoin and Lightning amounts don’t match."
      }
      return CheckoutRequest(destination, details.amountSat)
    }
  }
}
