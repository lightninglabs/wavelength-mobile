package engineering.lightning.wavewalletdk.client

import engineering.lightning.wavewalletdk.mobile.Mobile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The merchant token stays in memory. It contains the exact signed metadata. */
@Serializable
data class LnurlTerms(val description: String, val min: Long, val max: Long, val token: String)

/** Only fetch and invoice perform HTTP. No call submits a payment. */
object LnurlPay {
  @Serializable private data class Request(val action: String, val link: String,
    val network: String = "", val token: String = "", val amount: Long = 0)
  @Serializable private data class Merchant(val domain: String)
  @Serializable private data class Result(val invoice: String)

  private suspend inline fun <reified T> call(request: Request): T = withContext(Dispatchers.IO) {
    val data = Json.encodeToString(Request.serializer(), request).toByteArray()
    Json.decodeFromString<T>(String(Mobile.lnurlPay(data)))
  }

  /** Decode locally before asking for permission to contact this host. */
  suspend fun domain(link: String): String = call<Merchant>(Request("inspect", link)).domain

  /** Fetch the merchant description and whole-sat limits after consent. */
  suspend fun fetch(link: String): LnurlTerms = call(Request("fetch", link))

  /** Request a network-specific invoice bound to the exact offer and amount. */
  suspend fun invoice(link: String, network: String, terms: LnurlTerms, amount: Long): String =
    call<Result>(Request("invoice", link, network, terms.token, amount)).invoice
}
