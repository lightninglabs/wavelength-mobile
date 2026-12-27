package engineering.lightning.wavelength

import android.app.Application
import engineering.lightning.wavelength.background.WalletWork
import engineering.lightning.wavelength.background.WalletFirebase
import engineering.lightning.wavelength.data.WalletSession

class WalletApplication : Application() {
  override fun onCreate() {
    super.onCreate()
    WalletFirebase.prepare(this)
    WalletWork.schedule(this)
  }
  val wallet by lazy { WalletSession(this) }

  // The new activity starts before the previous one stops. A second link
  // must never replace a review while the user is holding its Pay button.
  private val visible = mutableSetOf<WalletActivity>()

  internal fun started(activity: WalletActivity) {
    if (activity is CheckoutActivity && visible.isNotEmpty()) {
      activity.finish()
      return
    }
    visible.filterIsInstance<CheckoutActivity>().forEach { it.finish() }
    if (visible.isEmpty()) wallet.resume()
    visible.add(activity)
  }

  internal fun stopped(activity: WalletActivity) {
    if (visible.remove(activity) && visible.isEmpty()) wallet.pause()
  }
}
