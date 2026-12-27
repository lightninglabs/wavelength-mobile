package engineering.lightning.wavelength.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import engineering.lightning.wavelength.data.WalletNetwork
import engineering.lightning.wavelength.data.wholeSats
import engineering.lightning.wavelength.data.sats
import engineering.lightning.wavewalletdk.client.LnurlPay
import engineering.lightning.wavewalletdk.client.LnurlTerms
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Classify locally. The bridge validates the full payload before any HTTP. */
internal fun isLnurl(link: String): Boolean {
  var payload = link
  for (scheme in listOf("wavelength:", "lightning:")) {
    if (payload.startsWith(scheme, true)) payload = payload.substringAfter(':').removePrefix("//")
  }
  return payload.startsWith("lnurl1", true) || payload.startsWith("lnurlp:", true)
}

/** Host consent, then amount choice. The ordinary review still owns confirmation. */
@Composable internal fun LnurlCheckout(link: String, network: WalletNetwork,
  onInvoice: (String, String) -> Unit) {
  val scope = rememberCoroutineScope()
  val field = remember { TextFieldState() }
  var domain by remember { mutableStateOf<String?>(null) }
  var terms by remember { mutableStateOf<LnurlTerms?>(null) }
  var busy by remember { mutableStateOf(false) }
  var failed by remember { mutableStateOf(false) }

  LaunchedEffect(link) {
    try { domain = LnurlPay.domain(link) }
    catch (e: CancellationException) { throw e }
    catch (_: Exception) { failed = true }
  }
  val host = domain
  val offer = terms
  when {
    failed -> Text("Couldn’t verify this Lightning request. Ask for a new link.")
    host == null -> StatusLine("Reading link", true)
    else -> {
      Text(host, style = MaterialTheme.typography.titleLarge)
      if (offer == null) {
        Text("Connect to this site for payment details? It will see your IP address.")
      } else {
        Text(offer.description)
        if (offer.min == offer.max) Amount(offer.min)
        else {
          AmountInput(field)
          Text("${sats(offer.min)} – ${sats(offer.max)}")
        }
      }
      val amount = offer?.min?.takeIf { it == offer.max } ?: wholeSats(field.text.toString())
      if (busy) StatusLine("Checking request", true)
      else WalletButton(if (offer == null) "Continue" else "Review",
        offer == null || (amount != null && amount in offer.min..offer.max)) {
        if (!busy) {
          busy = true
          scope.launch {
            try {
              if (offer == null) terms = LnurlPay.fetch(link)
              else onInvoice(LnurlPay.invoice(link, network.wire, offer, requireNotNull(amount)), host)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
          }
        }
      }
    }
  }
}
