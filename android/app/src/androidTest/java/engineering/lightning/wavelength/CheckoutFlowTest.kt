package engineering.lightning.wavelength

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import engineering.lightning.wavelength.data.*
import engineering.lightning.wavelength.ui.CheckoutSheet
import engineering.lightning.wavelength.ui.WalletTheme
import engineering.lightning.wavewalletdk.client.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

/** The merchant, wallet data and gateway are fixtures. The Compose sheet and send path are real. */
class CheckoutFlowTest {
  @get:Rule val compose = createComposeRule()

  private class CheckoutGateway : PaymentGateway {
    var sends = 0
    val settle = CompletableDeferred<Unit>()
    override suspend fun entries() = emptyList<Entry>()
    override suspend fun prepare(terms: SendTerms): PrepareSendResult {
      check(terms.destination.value == "lntbs1fixture" && terms.amountSat == 0L)
      return PrepareSendResult(sendIntentId = "review", amountSat = 9714, invoiceDescription = "Northstar · 1 month",
        expectedFeeSat = 20, feeKnown = true, expectedTotalOutflowSat = 9734, totalOutflowKnown = true)
    }
    override suspend fun send(intentId: String): SendResult {
      check(intentId == "review")
      sends++
      settle.await()
      return SendResult(Entry(id = "receipt", kind = "send", amountSat = 9714, status = "complete"))
    }
    override suspend fun receive(amount: Long, note: String, requestId: String) = error("Unexpected receive")
    override suspend fun lookupReceive(requestId: String) = error("Unexpected lookup")
    override suspend fun deposit() = error("Unexpected deposit")
  }

  private fun capture(name: String) {
    if (InstrumentationRegistry.getArguments().getString("captureWalletScreens") != "1") return
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    File(instrumentation.targetContext.cacheDir, "checkout-$name.png").outputStream().use {
      instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
    }
  }

  @Test fun lockReviewHoldAndReturnOnlyAfterSettlement() {
    val gateway = CheckoutGateway()
    val journal = object : PaymentJournal {
      var ledger = PaymentLedger(2)
      override fun read() = ledger
      override fun write(value: PaymentLedger) { ledger = value }
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val payments = PaymentOperations(scope, gateway, journal, { true }, {})
    var returned by mutableStateOf(false)
    var opened by mutableStateOf(false)
    var phase by mutableStateOf(WalletPhase.LOCKED)
    try {
      compose.setContent {
        Box(Modifier.fillMaxSize()) {
          WalletTheme(false) {
            Surface(Modifier.fillMaxSize()) {
              Column(Modifier.systemBarsPadding().padding(28.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Text("Northstar", style = MaterialTheme.typography.titleLarge)
                HorizontalDivider()
                Text("Renew your plan", style = MaterialTheme.typography.headlineMedium)
                Text("1 month                     9,714 sats")
                OutlinedButton({ opened = true }, Modifier.fillMaxWidth()) { Text(if (returned) "Back at checkout" else "Open in wallet") }
              }
            }
          }
          if (opened && !returned) WalletTheme(true) {
            CheckoutSheet("lightning:lntbs1fixture", WalletUiState(phase = phase, info = Info(serverConnected = true)),
              payments, { _, _ -> InvoiceDetails(amountSat = 9714) }, { phase = WalletPhase.OPEN },
              payments::confirmCheckout, { returned = true })
          }
        }
      }
      compose.onNodeWithText("Open in wallet").assertIsDisplayed()
      capture("merchant")
      compose.onNodeWithText("Open in wallet").performClick()
      compose.onNodeWithText("Hold to pay").assertDoesNotExist()
      compose.onNodeWithText("Unlock Wavelength").performClick()
      val button = compose.onNodeWithText("Hold to pay")
      button.assertIsDisplayed()
      compose.runOnIdle { assertEquals(0, gateway.sends) }
      capture("review")
      compose.mainClock.autoAdvance = false
      button.performTouchInput { down(center) }
      compose.mainClock.advanceTimeBy(1100)
      compose.mainClock.autoAdvance = true
      compose.onNodeWithText("Sending").assertIsDisplayed()
      compose.onRoot().performTouchInput { up() }
      capture("sending")
      compose.runOnIdle {
        assertEquals(1, gateway.sends)
        assertFalse(returned)
        assertEquals("review", journal.ledger.pending?.intentId)
        gateway.settle.complete(Unit)
      }
      compose.onNodeWithText("Sent").assertIsDisplayed()
      capture("sent")
      compose.mainClock.advanceTimeBy(2000)
      compose.onNodeWithText("Back at checkout").assertIsDisplayed()
      capture("returned")
      assertEquals(1, gateway.sends)
    } finally { scope.cancel() }
  }
}
