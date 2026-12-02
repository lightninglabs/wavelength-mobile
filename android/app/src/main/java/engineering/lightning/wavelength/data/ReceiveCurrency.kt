package engineering.lightning.wavelength.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URI
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

/** Fiat codes offered by both mobile apps. Sats are always available. */
@Serializable
enum class ReceiveCurrency(val code: String, val fractionDigits: Int = 2) {
  SATS("sats", 0), USD("USD"), EUR("EUR"), GBP("GBP"), AUD("AUD"), BRL("BRL"),
  CAD("CAD"), CHF("CHF"), CNY("CNY"), CZK("CZK"), DKK("DKK"), HKD("HKD"), HUF("HUF"),
  INR("INR"), JPY("JPY", 0), KRW("KRW", 0), MXN("MXN"), NOK("NOK"), NZD("NZD"),
  PLN("PLN"), SEK("SEK"), SGD("SGD"), THB("THB"), TRY("TRY"), ZAR("ZAR");

  /** Parse the entire localized input without accepting signs or grouping. */
  internal fun parse(text: String, locale: Locale): FiatRequestAmount? {
    if (this == SATS || text.length !in 1..20) return null
    val localSeparator = DecimalFormatSymbols.getInstance(locale).decimalSeparator
    // Some Android decimal keypads emit a period even in comma locales.
    val separator = if (localSeparator in text) localSeparator else '.'
    val parts = text.split(separator)
    if (parts.size > 2 || parts.size == 2 && (fractionDigits == 0 || parts[1].length > fractionDigits)) return null
    val normalized = parts.map { part ->
      part.map { character -> character.digitToIntOrNull() ?: return null }.joinToString("")
    }.joinToString(".")
    val amount = normalized.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: return null
    return FiatRequestAmount(this, amount.toPlainString())
  }
}

/** Amount entered by the user, saved alongside the fixed-sat invoice. */
@Serializable
data class FiatRequestAmount(val currency: ReceiveCurrency, val decimal: String) {
  /** Format local digits and separators while keeping the ISO code visible. */
  fun formatted(locale: Locale = Locale.getDefault()): String {
    val digits = currency.fractionDigits
    val number = NumberFormat.getNumberInstance(locale).apply {
      minimumFractionDigits = digits
      maximumFractionDigits = digits
    }
    return "${number.format(decimal.toBigDecimal())} ${currency.code}"
  }

  /** Round the conversion once and enforce the wallet's amount range. */
  internal fun satoshis(price: BigDecimal): Long? {
    if (price.signum() <= 0) return null
    val sats = decimal.toBigDecimal().movePointRight(8).divide(price, 0, RoundingMode.HALF_UP)
    if (sats < BigDecimal.ONE || sats > BigDecimal.valueOf(MAX_SAT)) return null
    return sats.longValueExact()
  }
}

/** The global reference-rate preference. */
enum class RateProvider(val title: String) { YADIO("Yadio"), OFF("Off") }

/** The selected default remains stored when fiat lookups are turned off. */
data class ReceivePreferences(
  val defaultCurrency: ReceiveCurrency = ReceiveCurrency.SATS,
  val provider: RateProvider = RateProvider.YADIO,
) {
  val effectiveCurrency get() = if (provider == RateProvider.OFF) ReceiveCurrency.SATS else defaultCurrency
}

/** A BTC rate table dated by its provider, independent of the client cache age. */
internal class YadioRateTable private constructor(private val timestamp: Long, private val prices: JsonObject) {
  fun freshAt(now: Long) = now - timestamp in -60_000L..300_000L

  fun price(currency: ReceiveCurrency): BigDecimal? =
    (prices[currency.code] as? JsonPrimitive)?.contentOrNull?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }

  fun satoshis(amount: FiatRequestAmount): Long? = price(amount.currency)?.let(amount::satoshis)

  companion object {
    fun decode(raw: String): YadioRateTable {
      val response = Json.parseToJsonElement(raw).jsonObject
      require(response.getValue("base").jsonPrimitive.content == "BTC")
      val timestamp = response.getValue("timestamp").jsonPrimitive.long
      require(timestamp > 0)
      return YadioRateTable(timestamp, response.getValue("BTC").jsonObject)
    }
  }
}

/** Short-lived cache shared by all wallet networks. Only a public BTC table is requested. */
internal object YadioRates {
  const val attribution = "https://yadio.io"
  private val endpoint = URI("https://api.yadio.io/exrates/BTC").toURL()
  private val lock = Mutex()
  private var cached: Pair<YadioRateTable, Long>? = null

  suspend fun table(currency: ReceiveCurrency): YadioRateTable = lock.withLock {
    val now = System.currentTimeMillis()
    val previous = cached
    if (previous != null && previous.first.freshAt(now) &&
      now - previous.second in 0 until 120_000L && previous.first.price(currency) != null) {
      return@withLock previous.first
    }
    val table = withContext(Dispatchers.IO) {
      val connection = endpoint.openConnection() as HttpsURLConnection
      try {
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.instanceFollowRedirects = false
        check(connection.responseCode == 200)
        connection.inputStream.bufferedReader().use { YadioRateTable.decode(it.readText()) }
      } finally {
        connection.disconnect()
      }
    }
    val fetched = System.currentTimeMillis()
    check(table.freshAt(fetched))
    cached = table to fetched
    table
  }
}
