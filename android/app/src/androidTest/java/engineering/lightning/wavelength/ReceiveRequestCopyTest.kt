package engineering.lightning.wavelength

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import engineering.lightning.wavelength.ui.RequestCard
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ReceiveRequestCopyTest {
  @get:Rule val compose = createComposeRule()

  @Test fun copyWritesTheWholeInvoiceAndShowsConfirmation() {
    val invoice = "lntbs15u1fixture" + "x".repeat(350)
    compose.setContent { Column { RequestCard(invoice) } }

    compose.onNodeWithText("Copy").performClick()
    compose.onNodeWithText("Copied").assertIsDisplayed()
    compose.runOnIdle {
      val context = InstrumentationRegistry.getInstrumentation().targetContext
      val clipboard = context.getSystemService(ClipboardManager::class.java)
      assertEquals(invoice, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
    }
  }
}
