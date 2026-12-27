package engineering.lightning.wavelength

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Exercise the real wallet lifecycle only on an explicitly selected disposable emulator. */
class CheckoutHandoffTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private fun openCheckout(): ComponentActivity {
    assumeTrue(InstrumentationRegistry.getArguments().getString("checkoutHandoff") == "1")
    compose.setContent { Text("Merchant checkout") }
    val merchant = compose.activity
    compose.runOnIdle {
      merchant.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("lightning:lntbs1fixture"))
        .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(merchant.packageName))
    }
    compose.waitUntil(10_000) {
      compose.onAllNodesWithContentDescription("Close").fetchSemanticsNodes().isNotEmpty()
    }
    return merchant
  }

  @Test fun rotationKeepsTheCheckoutWindow() {
    openCheckout()
    // The merchant activity can be recreated. The checkout must survive.
    val checkout = compose.runOnIdle {
      ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
        .filterIsInstance<CheckoutActivity>().single().also {
          it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
    }
    compose.waitUntil(5_000) {
      checkout.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }
    compose.runOnIdle { assertFalse(checkout.isFinishing || checkout.isDestroyed) }
    compose.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
  }

  @Test fun browsableLinkOpensAboveTheCallerAndCloseReturnsToIt() {
    val merchant = openCheckout()
    compose.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
    compose.waitUntil(5_000) { merchant.hasWindowFocus() }
    compose.runOnIdle { assertEquals(Lifecycle.State.RESUMED, merchant.lifecycle.currentState) }
    compose.onNodeWithText("Merchant checkout").assertIsDisplayed()
  }
}
