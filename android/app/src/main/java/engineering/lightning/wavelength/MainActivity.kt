package engineering.lightning.wavelength

import android.app.KeyguardManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.compose.runtime.getValue
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import engineering.lightning.wavelength.data.WalletAppearance
import engineering.lightning.wavelength.ui.WalletApp
import engineering.lightning.wavelength.ui.WalletTheme

class MainActivity : WalletActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    wallet.openNotification(intent.getStringExtra("notification_network"),intent.getStringExtra("notification_receipt"))
    setContent {
      val state by wallet.state.collectAsStateWithLifecycle()
      val dark = when (state.appearance) { WalletAppearance.DARK -> true; WalletAppearance.LIGHT -> false; else -> isSystemInDarkTheme() }
      WalletTheme(dark) { WalletApp(wallet, ::authenticate) }
    }
  }

  override fun onNewIntent(intent: android.content.Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    wallet.openNotification(intent.getStringExtra("notification_network"),intent.getStringExtra("notification_receipt"))
  }
}

/** Both entry points obey the same device lock and own a single wallet session. */
abstract class WalletActivity : FragmentActivity() {
  protected val wallet get() = (application as WalletApplication).wallet

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (!BuildConfig.DEBUG) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    enableEdgeToEdge()
  }

  override fun onStart() {
    super.onStart()
    (application as WalletApplication).started(this)
  }

  override fun onStop() {
    (application as WalletApplication).stopped(this)
    super.onStop()
  }

  protected fun authenticate(success: () -> Unit) {
    val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) {
      // Emulator and devices without a screen lock still use encrypted storage.
      success(); return
    }
    if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
      wallet.reportError(IllegalStateException("Device authentication unavailable")); return
    }
    val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
      override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { success() }
    })
    prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Unlock Wavelength")
      .setAllowedAuthenticators(authenticators).build())
  }
}
