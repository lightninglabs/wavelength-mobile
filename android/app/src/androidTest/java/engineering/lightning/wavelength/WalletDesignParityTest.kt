package engineering.lightning.wavelength

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import engineering.lightning.wavewalletdk.client.*
import engineering.lightning.wavelength.data.*
import engineering.lightning.wavelength.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.Instant
import kotlinx.coroutines.cancel

class WalletDesignParityTest {
  @get:Rule val compose = createComposeRule()
  private val funds = listOf(WalletVTXO("f".repeat(64) + ":0", 30_000), WalletVTXO("b".repeat(64) + ":1", 12_000))
  private val dark = mutableStateOf(true)

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable private fun Page(title: String, body: @Composable ColumnScope.() -> Unit) {
    WalletTheme(dark.value) {
      Scaffold(topBar = { CenterAlignedTopAppBar(title = { Text(title) }) }) { padding ->
        FundPage(Modifier.padding(padding), body)
      }
    }
  }

  private fun capture(name: String) {
    if (InstrumentationRegistry.getArguments().getString("captureWalletScreens") != "1") return
    val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "wallet-design").apply { mkdirs() }
    File(directory, "$name.png").outputStream().use {
      compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
    }
  }

  private fun captureWindow(name: String) {
    if (InstrumentationRegistry.getArguments().getString("captureWalletScreens") != "1") return
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val directory = File(instrumentation.targetContext.cacheDir, "wallet-design").apply { mkdirs() }
    File(directory, "$name.png").outputStream().use {
      instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
    }
  }

  @Test fun exitReviewKeepsFeeAndDestinationBeforeConfirmation() {
    compose.setContent {
      var external by remember { mutableStateOf(false) }
      Page("Exit") {
        ExitReview(funds, remember { TextFieldState() }, external, { external = it }, 240, false, null, {}, {})
      }
    }
    compose.onNodeWithText("My on-chain wallet").assertIsDisplayed()
    compose.onNodeWithText("240 sats").assertIsDisplayed()
    compose.onNodeWithText("Confirm exit").assertIsEnabled()
    capture("exit-dark")
    compose.runOnIdle { dark.value = false }
    capture("exit-light")
    compose.onNodeWithText("Use another address").performClick()
    compose.onNodeWithText("Confirm exit").assertIsNotEnabled()
    compose.onNodeWithContentDescription("To").performTextInput("tb1example")
    compose.onNodeWithText("Confirm exit").assertIsEnabled()
  }

  @Test fun availableBalanceReviewsTheDisplayedQuote() {
    val quote = PrepareSendResult(sendIntentId = "fixture", amountSat = 22000, expectedFeeSat = 250, feeKnown = true, rail = "onchain")
    var reviewed: PrepareSendResult? = null
    compose.setContent {
      Page("Send") {
        SendDraft(remember { TextFieldState(SIGNET_ADDRESS) }, remember { TextFieldState() }, WalletNetwork.SIGNET,
          remember { SendAmounts() }, { _, _ -> error("Expected on-chain destination") }, { quote }) { _, _, result, _ -> reviewed = result }
      }
    }
    compose.onNodeWithContentDescription("Amount (sats)").performTextInput("3000")
    capture("send-dark")
    compose.runOnIdle { dark.value = false }
    capture("send-light")
    compose.onNodeWithText("Use available balance").performClick()
    compose.waitUntil(5_000) { compose.onAllNodesWithText("21,750").fetchSemanticsNodes().isNotEmpty() }
    compose.onNodeWithText("Review").performScrollTo().performClick()
    assertEquals(quote, reviewed)
    compose.onNodeWithText("Use available balance").performClick()
    compose.onNodeWithContentDescription("Amount (sats)").assertTextEquals("3000")
  }

  @Test fun invalidSendDestinationShowsAnInlineError() {
    compose.setContent {
      Page("Send") {
        SendDraft(remember { TextFieldState("not an address") }, remember { TextFieldState() }, WalletNetwork.SIGNET,
          remember { SendAmounts() }, { _, _ -> error("Expected on-chain destination") }, { error("No quote") }) { _, _, _, _ -> }
      }
    }
    compose.waitUntil(5_000) { compose.onAllNodesWithTag("send.destinationError").fetchSemanticsNodes().isNotEmpty() }
    compose.onNodeWithText("This isn’t a valid Bitcoin address or Lightning invoice.").assertIsDisplayed()
    compose.onNodeWithContentDescription("Amount (sats)").assertDoesNotExist()
    compose.onNodeWithText("Review").assertIsNotEnabled()
  }

  @Test fun refreshActionStaysVisibleWhenTheFundsListScrolls() {
    compose.setContent {
      WalletTheme(dark.value) {
        FundPage(Modifier, footer = { WalletButton("Start refresh") {} }) {
          repeat(20) { index -> Text("Expiry group $index", Modifier.height(60.dp)) }
        }
      }
    }
    compose.onNodeWithText("Start refresh").assertIsDisplayed()
    compose.onNodeWithText("Expiry group 19").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("Start refresh").assertIsDisplayed()
  }

  @Test fun completedRefreshMovesIntoTheTimelineAndOpensItsOwnReceipt() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val session = WalletSession(context)
    val newer = Entry(id = "new", kind = "send", status = "complete", note = "Newer payment",
      amountSat = 1700, createdAt = "2026-11-18T00:00:17Z")
    val older = newer.copy(id = "old", note = "Older payment", createdAt = "2026-11-18T00:00:15Z")
    val timestamp = Instant.parse("2026-11-18T00:00:16Z").epochSecond
    val receipt = CompletedRefresh("complete", 6200, timestamp)
    var wallet by mutableStateOf(WalletUiState(phase = WalletPhase.OPEN, balance = Balance(),
      refreshAmountSat = 6200, refreshStatus = "In progress",
      history = ActivityHistoryState(entries = listOf(newer, older), loaded = true)))
    try {
      compose.setContent {
        WalletTheme(dark.value) { WalletHome(session, wallet, rememberLazyListState()) {} }
      }
      val list = compose.onNodeWithTag("activity.list")
      list.performScrollToNode(hasTestTag("wallet.refresh.active"))
      compose.onNodeWithTag("wallet.refresh.active").assertIsDisplayed()

      compose.runOnIdle { wallet = wallet.copy(refreshAmountSat = null, completedRefreshes = listOf(receipt)) }
      list.performScrollToNode(hasText("6,200 sats"))
      compose.onNodeWithTag("wallet.refresh.active").assertDoesNotExist()
      val row = compose.onNodeWithText("6,200 sats").assertIsDisplayed()
      val top = row.fetchSemanticsNode().boundsInRoot.top
      assertTrue(compose.onNodeWithText("Newer payment").fetchSemanticsNode().boundsInRoot.top < top)
      assertTrue(compose.onNodeWithText("Older payment").fetchSemanticsNode().boundsInRoot.top > top)
      row.performClick()
      compose.onNodeWithText("Complete").assertIsDisplayed()
      compose.onNodeWithText(activityTime(Instant.ofEpochSecond(timestamp).toString())).assertIsDisplayed()
    } finally { session.scope.cancel() }
  }

  @Test fun onChainRequestShowsTheFullAddressWithCopyAndShare() {
    val address = "tb1q" + "x".repeat(58)
    compose.setContent {
      Page("Receive") { RequestCard(address, showAddress = true) }
    }
    compose.onNodeWithText(address).performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("Copy").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("Share").assertIsDisplayed()
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Test fun receiveOpensFocusedAndKeepsCreateVisibleWhileEditingNote() {
    var request: Pair<Long, String>? = null
    val keyboardVisible = mutableStateOf(false)
    compose.setContent {
      WalletTheme(dark.value) {
        ModalBottomSheet(onDismissRequest = {}, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
          val hasKeyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
          SideEffect { keyboardVisible.value = hasKeyboard }
          Column(Modifier.fillMaxWidth().fillMaxHeight(.95f).imePadding()) {
            ReceiveScreen(PaymentUiState(), emptyList(), { amount, note, _ -> request = amount to note }, {})
          }
        }
      }
    }
    compose.onNodeWithContentDescription("Amount (sats)").assertIsFocused()
    compose.waitUntil(5_000) { keyboardVisible.value }
    compose.onNodeWithContentDescription("Amount (sats)").performTextInput("1700")
    compose.onNodeWithText("Create request").assertIsDisplayed()
    compose.onNodeWithText("Note").performScrollTo().performClick()
    compose.onNodeWithContentDescription("Note").performTextInput("Parity")
    compose.onNodeWithText("Create request").assertIsDisplayed().performClick()
    assertEquals(1700L to "Parity", request)
  }

  @Test fun expiredFiatQuoteRequiresAnotherTapWhenTheAmountChanges() {
    var submitted: Pair<Long, FiatRequestAmount?>? = null
    val now = System.currentTimeMillis()
    var loads = 0
    compose.setContent {
      WalletTheme(dark.value) {
        Column(Modifier.fillMaxSize().imePadding()) {
          ReceiveScreen(PaymentUiState(), emptyList(), { amount, _, fiat -> submitted = amount to fiat }, {},
            preferences = ReceivePreferences(defaultCurrency = ReceiveCurrency.USD),
            loadRates = {
              val first = loads++ == 0
              val timestamp = if (first) now - 301_000 else now
              val rate = if (first) 100_000 else 80_000
              YadioRateTable.decode("""{"base":"BTC","timestamp":$timestamp,"BTC":{"USD":$rate,"EUR":80000}}""")
            })
        }
      }
    }
    compose.onNodeWithContentDescription("Currency, USD").performClick()
    compose.onNodeWithText("EUR").performClick()
    compose.onNodeWithContentDescription("Currency, EUR").performClick()
    compose.onNodeWithText("USD").performClick()
    compose.onNodeWithContentDescription("Amount (USD)").performTextInput("25")
    compose.onNodeWithText("≈ ${sats(25_000)}").assertIsDisplayed()
    compose.onNodeWithText("Create request").performClick()
    compose.onNodeWithText("Rate updated. Review the amount.").assertIsDisplayed()
    assertNull(submitted)
    compose.onNodeWithText("≈ ${sats(31_250)}").assertIsDisplayed()
    compose.onNodeWithText("Create request").performClick()
    assertEquals(31_250L to FiatRequestAmount(ReceiveCurrency.USD, "25"), submitted)
  }


  @Test fun amountlessInvoiceCanBeReviewedAsFiat() {
    var reviewed: Pair<Long, FiatRequestAmount?>? = null
    var rateLoads = 0
    compose.setContent {
      Page("Send") {
        SendDraft(remember { TextFieldState("lntbs1example") }, remember { TextFieldState() },
          WalletNetwork.SIGNET, remember { SendAmounts() }, { _, _ -> InvoiceDetails() },
          { error("Unexpected maximum") }, loadRates = {
            val now = System.currentTimeMillis()
            val timestamp = if (++rateLoads == 1) now - 301_000 else now
            YadioRateTable.decode("""{"base":"BTC","timestamp":$timestamp,"BTC":{"USD":100000}}""")
          }
        ) { amount, _, _, fiat -> reviewed = amount to fiat }
      }
    }
    compose.onNodeWithContentDescription("Currency, sats").performClick()
    compose.onNodeWithText("USD").assertIsDisplayed()
    captureWindow("android-send-currency-picker")
    compose.onNodeWithText("USD").performClick()
    compose.onNodeWithContentDescription("Currency, USD").assertExists()
    compose.onNodeWithContentDescription("Amount (USD)").performTextInput("25")
    compose.onNodeWithText("≈ ${sats(25_000)}").performScrollTo().assertIsDisplayed()
    captureWindow("android-usd-send-quote")
    compose.onNodeWithText("Review").performScrollTo().performClick()
    compose.waitUntil(5_000) { reviewed != null }
    assertEquals(2, rateLoads)
    assertEquals(25_000L to FiatRequestAmount(ReceiveCurrency.USD, "25"), reviewed)
  }

}

// BIP-350 test vector.
private const val SIGNET_ADDRESS = "tb1pqqqqp399et2xygdj5xreqhjjvcmzhxw4aywxecjdzew6hylgvsesf3hn0c"
