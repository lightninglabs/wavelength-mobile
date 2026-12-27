package engineering.lightning.wavelength

import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import engineering.lightning.wavelength.data.WalletAppearance
import engineering.lightning.wavelength.data.WalletPhase
import engineering.lightning.wavelength.ui.CheckoutSheet
import engineering.lightning.wavelength.ui.WalletTheme

/** One browser request per window. Closing never opens a URL supplied by the caller. */
class CheckoutActivity : WalletActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val link = intent.dataString
    if (intent.action != Intent.ACTION_VIEW || link == null || savedInstanceState != null ||
      intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) {
      finish()
      return
    }
    val payments = wallet.payments
    setContent {
      val state by wallet.state.collectAsStateWithLifecycle()
      val dark = when (state.appearance) {
        WalletAppearance.DARK -> true
        WalletAppearance.LIGHT -> false
        else -> isSystemInDarkTheme()
      }
      WalletTheme(dark) {
        CheckoutSheet(link, state, payments, wallet.client::decodeInvoice,
          unlock = { authenticate { if (!isFinishing && wallet.payments === payments) wallet.open() } },
          confirm = { quote ->
            !isFinishing && lifecycle.currentState == Lifecycle.State.RESUMED &&
              hasWindowFocus() && payments === wallet.payments && payments.confirmCheckout(quote)
          },
          close = ::finish)
      }
    }
  }

  // Reject the whole gesture if another window obscures any part of the review.
  override fun dispatchTouchEvent(event: MotionEvent): Boolean {
    val obscured = MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED
    if (event.flags and obscured == 0) return super.dispatchTouchEvent(event)
    val cancel = MotionEvent.obtain(event)
    cancel.action = MotionEvent.ACTION_CANCEL
    try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
    return true
  }

  override fun onStop() {
    // Unlock may switch to the system credential screen. Once open, never
    // restore an old checkout over a different page or another wallet.
    if (wallet.state.value.phase == WalletPhase.OPEN) finish()
    super.onStop()
  }
}
