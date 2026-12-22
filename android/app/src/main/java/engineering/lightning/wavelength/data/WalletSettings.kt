package engineering.lightning.wavelength.data

import android.app.KeyguardManager
import android.content.Context
import engineering.lightning.wavewalletdk.client.WalletConfig
import java.net.URI
import kotlinx.serialization.json.Json

/** Wallet directories, credentials and operation journals share this namespace. */
enum class WalletNetwork(val wire: String, val title: String, val invoiceHrp: String,
  val operator: String, val swap: String, val esplora: String) {
  SIGNET("signet", "Signet", "lntbs", "signet.wavelength.lightning.finance:443",
    "swap.signet.wavelength.lightning.finance:443", "https://mempool-signet.testnet.lightningcluster.com/api"),
  TESTNET("testnet", "Testnet", "lntb", "test.wavelength.lightning.finance:443",
    "swap.test.wavelength.lightning.finance:443", "https://mempool-testnet3.testnet.lightningcluster.com/api"),
  MAINNET("mainnet", "Mainnet", "lnbc", "wavelength.lightning.finance:443",
    "swap.wavelength.lightning.finance:443", "https://mempool.staging.lightningcluster.com/api"),
  REGTEST("regtest", "Regtest", "lnbcrt", "", "", "");

  fun acceptsInvoice(value: String): Boolean = Regex("^${invoiceHrp}(?:[0-9]+[munp]?)?1", RegexOption.IGNORE_CASE).containsMatchIn(value)
  companion object { fun fromWire(value: String?) = entries.firstOrNull { it.wire == value } ?: SIGNET }
}

/** Time allowed to return to a previously authenticated wallet after backgrounding. */
enum class AutoLockDelay(val seconds: Int, val title: String) {
  IMMEDIATELY(0, "Immediately"), THIRTY_SECONDS(30, "30 seconds"),
  ONE_MINUTE(60, "1 minute"), FIVE_MINUTES(300, "5 minutes");

  /** At the deadline the wallet requires fresh authentication. */
  internal fun permitsResume(startedAt: Long, now: Long) = now - startedAt in 0 until seconds * 1_000L
}

enum class WalletAppearance(val title: String) { SYSTEM("System"), DARK("Signal Dark"), LIGHT("Porcelain Light") }

enum class CaptureLevel(val wire: String, val title: String) { ERROR("error", "Error"), WARN("warn", "Warning"), INFO("info", "Info"), DEBUG("debug", "Debug"), TRACE("trace", "Trace") }

data class EndpointOverrides(val operator: String = "", val swap: String = "", val esplora: String = "") {
  fun validated(): EndpointOverrides {
    val value = copy(operator = operator.trim(), swap = swap.trim(), esplora = esplora.trim().trimEnd('/'))
    require(listOf(value.operator, value.swap, value.esplora).none { it.any(Char::isWhitespace) }) { "Endpoints cannot contain spaces." }
    if (value.esplora.isNotEmpty()) {
      val uri = URI(value.esplora)
      require(uri.scheme in listOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null) { "Enter an HTTP or HTTPS Esplora URL." }
    }
    return value
  }
}

data class CreditLimits(val use: Long = 10_000, val topup: Long = 10_000) {
  init { require(use >= 0 && topup >= 0) { "Credit limits cannot be negative." } }
}

data class NetworkSettings(val endpoints: EndpointOverrides = EndpointOverrides(), val credit: CreditLimits = CreditLimits()) {
  fun config(network: WalletNetwork, directory: String, captureLevel: CaptureLevel = CaptureLevel.INFO): WalletConfig {
    require(network != WalletNetwork.REGTEST || listOf(endpoints.operator, endpoints.swap, endpoints.esplora).all { it.isNotBlank() }) {
      "Set the Regtest connection before starting its wallet."
    }
    return WalletConfig(dataDir = directory, network = network.wire,
      walletType = "lwwallet", hostDrivenIngress = true,
      serverTransport = transport(network, endpoints.operator), swapServerTransport = transport(network, endpoints.swap),
      arkChannelsEnabled = true,
      serverAddress = endpoints.operator.ifBlank { null }, swapServerAddress = endpoints.swap.ifBlank { null },
      swapNotificationIssuer = engineering.lightning.wavelength.BuildConfig.FIREBASE_RELAY_SWAP_ISSUER.takeIf {
        network.wire == engineering.lightning.wavelength.BuildConfig.FIREBASE_RELAY_NETWORK &&
          endpoints == EndpointOverrides() && it.matches(Regex("0[23][a-f0-9]{64}"))
      },
      walletEsploraUrl = endpoints.esplora.ifBlank { null },
      serverInsecure = insecure(network, endpoints.operator), swapServerInsecure = insecure(network, endpoints.swap),
      allowMainnet = network == WalletNetwork.MAINNET, diagnosticLogs = true,
      walletPollIntervalSeconds = when (network) { WalletNetwork.MAINNET -> 30; WalletNetwork.REGTEST -> 1; else -> 10 }, debugLevel = captureLevel.wire)
  }
}

/**
 * An address with an HTTP scheme names the REST gateway of a service. The REST
 * client takes TLS from the scheme alone, so plain HTTP is for regtest only.
 */
private fun transport(network: WalletNetwork, address: String) = when {
  address.startsWith("https://", ignoreCase = true) -> "rest"
  address.startsWith("http://", ignoreCase = true) && network == WalletNetwork.REGTEST -> "rest"
  else -> "grpc"
}

/** Only a regtest service may skip TLS, and an `https` address still asks for it. */
private fun insecure(network: WalletNetwork, address: String) =
  network == WalletNetwork.REGTEST && !address.startsWith("https://", ignoreCase = true)

/** Global interaction preferences, with connection and credit limits per wallet. */
class WalletPreferences(context: Context) {
  private val preferences = context.getSharedPreferences("wallet-settings", Context.MODE_PRIVATE)
  private val secureDevice = context.getSystemService(KeyguardManager::class.java).isDeviceSecure
  val captureLevel get() = CaptureLevel.entries.firstOrNull { it.wire == preferences.getString("capture-level", null) } ?: CaptureLevel.INFO
  fun captureLevel(value: CaptureLevel) { check(preferences.edit().putString("capture-level", value.wire).commit()) { "Could not save capture level." } }
  val selectedNetwork get() = WalletNetwork.fromWire(preferences.getString("network", null))
  val appearance get() = runCatching { WalletAppearance.valueOf(preferences.getString("appearance", "SYSTEM")!!) }.getOrDefault(WalletAppearance.SYSTEM)
  val authentication get() = preferences.getBoolean("authentication", secureDevice)
  val receivePreferences get() = ReceivePreferences(
    ReceiveCurrency.entries.firstOrNull { it.code == preferences.getString("receive-currency", null) } ?: ReceiveCurrency.SATS,
    RateProvider.entries.firstOrNull { it.name == preferences.getString("rate-provider", null) } ?: RateProvider.YADIO,
  )

  fun receiveCurrency(value: ReceiveCurrency) {
    check(preferences.edit().putString("receive-currency", value.code).commit()) { "Could not save currency." }
  }

  fun rateProvider(value: RateProvider) {
    check(preferences.edit().putString("rate-provider", value.name).commit()) { "Could not save rate provider." }
  }

  fun legacyReceiveFiat(network: WalletNetwork, id: String): FiatRequestAmount? =
    preferences.getString("${network.wire}.receive-fiat.$id", null)?.let {
      runCatching { Json.decodeFromString<FiatRequestAmount>(it) }.getOrNull()
    }

  fun pureLightningOffer(network: WalletNetwork) = PureLightningOffer.entries.firstOrNull {
    it.name == preferences.getString("${network.wire}.pure-lightning-offer", null)
  } ?: PureLightningOffer.NONE

  fun pureLightningOffer(network: WalletNetwork, value: PureLightningOffer) {
    check(preferences.edit().putString("${network.wire}.pure-lightning-offer", value.name).commit()) { "Could not save this choice." }
  }

  val autoLockDelay get() = AutoLockDelay.entries.firstOrNull {
    it.seconds == preferences.getInt("auto-lock-seconds", 0)
  } ?: AutoLockDelay.IMMEDIATELY

  fun autoLockDelay(value: AutoLockDelay) {
    check(preferences.edit().putInt("auto-lock-seconds", value.seconds).commit()) { "Could not save auto-lock delay." }
  }

  fun network(network: WalletNetwork): NetworkSettings {
    fun text(key: String) = preferences.getString("${network.wire}.$key", "").orEmpty()
    // Keep saved caps, including zero, before falling back to the standard send limits.
    val defaults = CreditLimits()
    val credit = CreditLimits(preferences.getLong("${network.wire}.credit", defaults.use),
      preferences.getLong("${network.wire}.topup", defaults.topup))
    return NetworkSettings(EndpointOverrides(text("operator"), text("swap"), text("esplora")), credit)
  }
  fun select(network: WalletNetwork) { check(preferences.edit().putString("network", network.wire).commit()) { "Could not save the selected network." } }
  fun appearance(value: WalletAppearance) { check(preferences.edit().putString("appearance", value.name).commit()) { "Could not save appearance." } }
  fun authentication(value: Boolean) { check(preferences.edit().putBoolean("authentication", value).commit()) { "Could not save security preference." } }
  fun endpoints(network: WalletNetwork, value: EndpointOverrides) {
    val valid = value.validated()
    check(preferences.edit().putString("${network.wire}.operator", valid.operator).putString("${network.wire}.swap", valid.swap)
      .putString("${network.wire}.esplora", valid.esplora).commit()) { "Could not save the connection." }
  }
}
