package engineering.lightning.wavelength

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import engineering.lightning.wavelength.ui.CheckoutReview
import engineering.lightning.wavelength.ui.WalletTheme
import engineering.lightning.wavewalletdk.client.PrepareSendResult
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CheckoutSheetTest {
  @get:Rule val compose = createComposeRule()

  @Test fun browserLinksResolveOnlyToCheckout() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    fun handlers(link: String) = context.packageManager.queryIntentActivities(
      Intent(Intent.ACTION_VIEW, Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE)
        .setPackage(context.packageName), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
    ).map { it.activityInfo.name }
    listOf("lightning:lnbc1example", "bitcoin:bc1ptest", "wavelength:lnbc1example",
      "lnurlp://example.com").forEach {
      assertEquals(listOf(CheckoutActivity::class.java.name), handlers(it))
    }
    assertTrue(handlers("https://example.com").isEmpty())
    assertTrue(handlers("lnurlw://example.com").isEmpty())
  }

  @Test fun tapOrDragCancelsAndContinuousHoldPaysOnce() {
    var sends = 0
    val quote = PrepareSendResult(sendIntentId = "review", amountSat = 9714, invoiceDescription = "Coffee",
      expectedFeeSat = 20, feeKnown = true, expectedTotalOutflowSat = 9734)
    compose.setContent { WalletTheme { Column { CheckoutReview(quote) { sends++ } } } }
    compose.onNodeWithText("Coffee").assertIsDisplayed()
    compose.onNodeWithText("20 sats").assertIsDisplayed()
    val button = compose.onNodeWithText("Hold to pay")
    button.performTouchInput { click() }
    compose.runOnIdle { assertEquals(0, sends) }
    compose.mainClock.autoAdvance = false
    button.performTouchInput { down(center) }
    compose.mainClock.advanceTimeBy(300)
    button.performTouchInput { moveTo(center.copy(y = -50f)); up() }
    compose.mainClock.advanceTimeBy(1000)
    assertEquals(0, sends)
    button.performTouchInput { down(center) }
    compose.mainClock.advanceTimeBy(1100)
    button.performTouchInput { up() }
    compose.mainClock.advanceTimeBy(1100)
    compose.mainClock.autoAdvance = true
    compose.runOnIdle { assertEquals(1, sends) }
  }
}
