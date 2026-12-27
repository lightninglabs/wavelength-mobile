package engineering.lightning.wavelength

import engineering.lightning.wavelength.data.*
import engineering.lightning.wavewalletdk.client.InvoiceDetails
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class CheckoutRequestTest {
  private suspend fun resolve(value: String, amount: Long? = 9714L) =
    CheckoutRequest.resolve(value, WalletNetwork.SIGNET) { invoice, network ->
      require(invoice == "lntbs1example" && network == "signet")
      InvoiceDetails(amountSat = amount)
    }

  @Test fun schemesPreserveTerms() = runTest {
    val request = resolve("lightning:lntbs1example")
    assertEquals(9714L, request.amount)
    assertEquals(request, resolve("wavelength:lntbs1example"))
    assertEquals(request, resolve("wavelength://lightning:lntbs1example"))
    assertNull(resolve("lightning:lntbs1example", null).amount)
    val bitcoin = resolve("bitcoin:mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn?amount=0.00009714")
    assertFalse(bitcoin.destination.lightning)
    assertEquals(9714L, bitcoin.amount)
    assertEquals(bitcoin, resolve("wavelength:bitcoin:mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn?amount=0.00009714"))
    assertTrue(resolve("bitcoin:mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn?amount=0.00009714&lightning=lntbs1example").destination.lightning)
  }

  @Test fun noSilentFallbackOrAmountOverride() = runTest {
    listOf("bitcoin:1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", "bitcoin:garbage", "https://example.com", "wavelength:send?confirm=true", "lightning:lnbc1example",
      "lightning:lnurl1example", "lightning:lntbs1example?amount=1", "lightning:lntbs1example#extra",
      "bitcoin:tb1ptest?amount=1&amount=2", "bitcoin:tb1ptest?req-extra=1",
      "bitcoin:tb1ptest?amount=1&lightning=lntbs1example", "bitcoin:tb1ptest?lightning=lnbc1example"
    ).forEach { assertTrue(it, runCatching { resolve(it) }.isFailure) }
  }
}
