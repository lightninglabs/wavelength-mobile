package engineering.lightning.wavelength

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import engineering.lightning.wavelength.data.*
import engineering.lightning.wavelength.ui.*
import engineering.lightning.wavewalletdk.client.*
import engineering.lightning.wavewalletdk.client.AutomaticChannelStatus.State
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PureLightningScreenTest {
  @get:Rule val compose = createComposeRule()

  private fun status(state: State, enabled: Boolean = true) =
    AutomaticChannelStatus(available = true, enabled = enabled, state = state, requiredBalanceSat = 42_000,
      lastError = if (state == State.RETRYING) "open channel: connection lost" else "")

  private fun capture(name: String) {
    if (InstrumentationRegistry.getArguments().getString("captureWalletScreens") != "1") return
    compose.waitForIdle()
    val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "wallet-design").apply { mkdirs() }
    File(directory, "pure-lightning-$name.png").outputStream().use {
      compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
    }
  }

  private val split = Balance(confirmedSat = 43_250, channelSat = 41_000)
  private val whole = Balance(confirmedSat = 84_250)
  private val payments = ActivityHistoryState(loaded = true, entries = listOf(
    Entry(id = "c", kind = "send", status = "complete", note = "Coffee", amountSat = -420, createdAt = "2026-12-22T09:12:00Z"),
    Entry(id = "b", kind = "receive", status = "complete", amountSat = 20_000, createdAt = "2026-12-21T17:40:00Z"),
    Entry(id = "a", kind = "send", status = "complete", note = "Podcast tip", amountSat = -21, createdAt = "2026-12-21T08:03:00Z")))

  private fun home(initial: WalletUiState, test: (MutableState<WalletUiState>) -> Unit) {
    val session = WalletSession(InstrumentationRegistry.getInstrumentation().targetContext)
    val wallet = mutableStateOf(initial)
    try {
      compose.setContent { WalletTheme(true) { WalletHome(session, wallet.value, rememberLazyListState()) {} } }
      test(wallet)
    } finally { session.scope.cancel() }
  }

  private fun wallet(state: State, balance: Balance, offer: PureLightningOffer = PureLightningOffer.NONE,
    enabled: Boolean = true) = WalletUiState(phase = WalletPhase.OPEN, balance = balance, history = payments,
    pureLightning = PureLightning(status(state, enabled), offer))

  @Test fun homeKeepsTheTotalAndNamesOnlyWhatIsNotSettled() {
    home(wallet(State.READY, split)) { wallet ->
      compose.onNodeWithText("84,250").assertIsDisplayed()
      compose.onNodeWithTag("wallet.pure-lightning").assertDoesNotExist()
      compose.onNodeWithText("Reload").assertExists()
      capture("ready")

      compose.runOnIdle { wallet.value = wallet(State.REFRESHING, split) }
      compose.onNodeWithText("84,250").assertIsDisplayed()
      compose.onNodeWithText("41,000 sats refreshing").assertIsDisplayed()
      capture("refreshing")

      compose.runOnIdle { wallet.value = wallet(State.MOVING_ON_CHAIN, split) }
      compose.onNodeWithText("Part of your balance is moving on-chain").assertIsDisplayed()
      capture("moving-on-chain")

      compose.runOnIdle { wallet.value = wallet(State.WAITING_FOR_FUNDS, Balance(pendingInSat = 84_250)) }
      compose.onNodeWithText("Starts after your funds confirm").assertExists()
      capture("waiting-for-funds")

      compose.runOnIdle { wallet.value = wallet(State.WAITING_FOR_REFRESH, whole) }
      compose.onNodeWithText("Starts after your balance refreshes").assertExists()

      compose.runOnIdle { wallet.value = wallet(State.RETRYING, split) }
      compose.onNodeWithText("41,000 sats refreshing").assertIsDisplayed()

      compose.runOnIdle { wallet.value = wallet(State.SETTING_UP, whole) }
      compose.onNodeWithText("Setting up").assertExists()
      capture("setting-up")
    }
  }

  @Test fun offerOpensTheUpgradeAndSettingsKeepsARow() {
    home(wallet(State.OFF, whole, PureLightningOffer.USEFUL, enabled = false)) { wallet ->
      compose.onNodeWithText("Upgrade to Pure Lightning").assertIsDisplayed()
      capture("offer")
      compose.onNodeWithText("Learn more").performClick()
      compose.onNodeWithText("Upgrade").assertIsEnabled()
      capture("upgrade")
      compose.onNodeWithContentDescription("Back").performClick()

      compose.runOnIdle { wallet.value = wallet(State.OFF, whole, PureLightningOffer.DISMISSED, enabled = false) }
      compose.onNodeWithText("Upgrade to Pure Lightning").assertDoesNotExist()
      compose.onNodeWithContentDescription("Settings").performClick()
      compose.onNodeWithText("Pure Lightning").assertIsDisplayed()
      compose.onNodeWithText("Off").assertIsDisplayed()
      capture("settings")
    }
  }

  private fun screen(feature: MutableState<PureLightning>, balance: Balance, change: suspend (Boolean) -> Unit) =
    compose.setContent {
      WalletTheme(true) {
        @OptIn(ExperimentalMaterial3Api::class)
        Scaffold(topBar = { CenterAlignedTopAppBar(title = { Text("Pure Lightning") }) }) { padding ->
          PureLightningScreen(feature.value, balance, Modifier.padding(padding), change)
        }
      }
    }

  @Test fun switchTurnsItOffAndAFailureIsShown() {
    val feature = mutableStateOf(PureLightning(status(State.READY)))
    val requests = mutableListOf<Boolean>()
    var fails = true
    screen(feature, split) {
      requests += it
      if (fails) error("Wallet is busy.")
      feature.value = PureLightning(status(State.TURNING_OFF, enabled = false))
    }
    compose.onNodeWithText("Ready").assertIsDisplayed()
    capture("setting")
    compose.onNode(isToggleable()).performClick()
    compose.onNodeWithText("Wallet is busy.").assertIsDisplayed()
    compose.onNode(isToggleable()).assertIsOn()

    fails = false
    compose.onNode(isToggleable()).performClick()
    compose.onNodeWithText("Turning off").assertIsDisplayed()
    compose.onNode(isToggleable()).assertIsOff()
    assertEquals(listOf(false, false), requests)
  }

  @Test fun lowBalanceNamesTheMinimumAndOffersNoUpgrade() {
    val feature = mutableStateOf(PureLightning(status(State.NEEDS_BALANCE)))
    screen(feature, Balance(confirmedSat = 8_400)) {}
    compose.onNodeWithText("Starts when your balance reaches 42,000 sats").assertIsDisplayed()

    compose.runOnIdle { feature.value = PureLightning(status(State.OFF, enabled = false)) }
    compose.onNodeWithText("You need a little more balance").assertIsDisplayed()
    compose.onNodeWithText("Pure Lightning needs at least 42,000 sats in your wallet.").assertIsDisplayed()
    compose.onNodeWithText("Upgrade").assertDoesNotExist()
    capture("low-balance")
  }

  @Test fun failedSetupSaysTheBalanceIsUntouched() {
    screen(mutableStateOf(PureLightning(status(State.RETRYING))), whole) {}
    compose.onNodeWithText("Pure Lightning isn’t set up").assertIsDisplayed()
    compose.onNodeWithText("Setup didn’t finish. Your balance hasn’t changed.").assertIsDisplayed()
    compose.onNodeWithText("Try again").assertIsEnabled()
    capture("failed")
  }
}
