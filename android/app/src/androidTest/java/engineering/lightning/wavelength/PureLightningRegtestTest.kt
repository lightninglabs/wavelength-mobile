package engineering.lightning.wavelength

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import engineering.lightning.wavelength.data.*
import engineering.lightning.wavelength.ui.*
import engineering.lightning.wavewalletdk.client.AutomaticChannelStatus.State
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * Opt-in live test on a disposable emulator. It uses the app the way a user
 * does: create a wallet, upgrade, pay an ordinary invoice, send on-chain, turn
 * it off again.
 *
 * Another terminal funds the address in the log and keeps mining blocks. See
 * docs/pure-lightning.md for the arguments.
 */
class PureLightningRegtestTest {
  @get:Rule val compose = createComposeRule()

  private val arguments = InstrumentationRegistry.getArguments()

  private class IsolatedContext(base: Context) : ContextWrapper(base) {
    private val id = UUID.randomUUID().toString()
    val root = File(base.cacheDir, "regtest-$id").apply { mkdirs() }
    override fun getNoBackupFilesDir() = root
    override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("regtest-$id-$name", mode)!!
  }

  private fun argument(name: String) = requireNotNull(arguments.getString(name)) { "Pass -e $name" }

  private fun capture(name: String) {
    compose.waitForIdle()
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val directory = File(instrumentation.targetContext.cacheDir, "wallet-design").apply { mkdirs() }
    // The payment sheet is a window of its own, so take the whole screen.
    File(directory, "regtest-$name.png").outputStream().use {
      instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
    }
  }

  private fun waitFor(what: String, minutes: Long = 5, reached: () -> Boolean) {
    val started = System.currentTimeMillis()
    try { compose.waitUntil(minutes * 60_000) { reached() } }
    catch (timeout: ComposeTimeoutException) { throw AssertionError("Not reached: $what", timeout) }
    Log.i(TAG, "$what after ${(System.currentTimeMillis() - started) / 1000}s")
  }

  private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

  @Test fun upgradePayAndTurnOff() {
    assumeTrue(arguments.getString("liveRegtest") == "1")
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    // Upgrading asks to send the refresh reminder. The system dialog would cover the app.
    if (Build.VERSION.SDK_INT >= 33) {
      instrumentation.uiAutomation.grantRuntimePermission(
        instrumentation.targetContext.packageName, Manifest.permission.POST_NOTIFICATIONS)
    }
    val context = IsolatedContext(instrumentation.targetContext)
    WalletPreferences(context).apply {
      select(WalletNetwork.REGTEST)
      authentication(false)
      endpoints(WalletNetwork.REGTEST, EndpointOverrides(argument("operator"), argument("swap"), argument("esplora")))
    }
    val session = runBlocking(Dispatchers.Main) { WalletSession(context).also { it.resume() } }
    try {
      compose.setContent { WalletTheme(true) { WalletApp(session) { it() } } }
      walk(session)
    } finally {
      runBlocking(Dispatchers.Main) { session.pause(); session.scope.cancel() }
      runBlocking { session.client.stop() }
      context.root.deleteRecursively()
    }
  }

  private fun walk(session: WalletSession) {
    waitFor("setup", 2) { shown("Create wallet") }
    compose.onNodeWithText("Create wallet").performClick()
    waitFor("recovery words", 1) { shown("Reveal words") }
    compose.onNodeWithText("Reveal words").performClick()
    compose.onNodeWithText("I saved my recovery words").performClick()
    compose.onNodeWithText("Create wallet").performClick()
    waitFor("wallet connected") { session.state.value.info?.serverConnected == true && shown("Balance") }

    val address = runBlocking { session.client.newDepositAddress().address }
    Log.i(TAG, "WAVELENGTH_FUND_THIS_ADDRESS=$address")
    waitFor("funds confirmed", 10) {
      val wallet = session.state.value
      val required = wallet.pureLightning.status?.requiredBalanceSat ?: return@waitFor false
      val balance = wallet.balance ?: return@waitFor false
      balance.confirmedSat >= required && balance.pendingSat == 0L
    }
    val funded = session.state.value.balance!!.totalSat

    openSetting()
    compose.onNodeWithText("Upgrade").assertIsEnabled().performClick()
    waitFor("setting on", 1) { session.state.value.pureLightning.on }
    waitFor("setting up shown", 1) { !shown("Upgrade") }
    capture("setting-up")
    waitFor("ready") { session.state.value.pureLightning.status?.state == State.READY }
    waitFor("ready shown", 1) { shown("Ready") }
    capture("ready")
    leaveSettings()
    waitFor("money moved into the channel", 1) { (session.state.value.balance?.channelSat ?: 0) > 0 }
    val ready = session.state.value.balance!!
    assertEquals("Setting up must not change the balance", funded, ready.totalSat)
    assertEquals("All of it is set up", 0L, ready.confirmedSat)
    capture("home")

    compose.onNodeWithText("Send").performClick()
    compose.onNodeWithContentDescription("Invoice or Bitcoin address").performTextInput(argument("invoice"))
    waitFor("invoice decoded", 1) { shown("Change") }
    compose.onNodeWithText("Review").performScrollTo().performClick()
    waitFor("quote", 1) { shown("Confirm") }
    compose.onNodeWithText("Details").performClick()
    compose.onNodeWithText("Pure Lightning").assertExists("The payment must not use a swap")
    capture("review")
    compose.onNodeWithText("Confirm").performScrollTo().performClick()
    waitFor("sent", 1) { shown("Sent") }
    capture("sent")
    val payment = session.payments.state.value.result!!
    waitFor("payment leaves the channel", 1) {
      val now = session.state.value.balance!!
      now.channelSat < ready.channelSat && now.confirmedSat == ready.confirmedSat
    }
    Espresso.pressBack()

    // All of the balance is set up for Lightning, and the user can still send
    // it on-chain without knowing that.
    val paid = session.state.value.balance!!
    compose.onNodeWithText("Send").performClick()
    compose.onNodeWithContentDescription("Invoice or Bitcoin address").performTextInput(argument("address"))
    compose.onNodeWithContentDescription("Amount (sats)").performTextInput("100000")
    compose.onNodeWithText("Review").performScrollTo().performClick()
    waitFor("on-chain quote", 1) { shown("Confirm") }
    compose.onNodeWithText("Goes out in the next round, then confirms on-chain.").assertExists()
    capture("review-onchain")
    val outflow = session.payments.state.value.quote!!.expectedTotalOutflowSat
    compose.onNodeWithText("Confirm").performScrollTo().performClick()
    waitFor("on-chain payment started", 2) { session.payments.state.value.result != null }
    capture("sent-onchain")
    val withdrawal = session.payments.state.value.result!!
    Espresso.pressBack()
    // The balance drops once the round is done. Until then "ready" may be from before the payment.
    waitFor("on-chain payment done") { session.state.value.balance!!.totalSat <= paid.totalSat - 100_000 }
    waitFor("ready again") {
      val now = session.state.value
      now.pureLightning.status?.state == State.READY && (now.balance?.channelSat ?: 0) > 0
    }
    val again = session.state.value.balance!!
    // The round sets the final fee, which may be below the quote.
    val left = again.totalSat + again.creditAvailableSat
    assertTrue("The wallet loses only what the user sent",
      left >= paid.totalSat - outflow && left < paid.totalSat - 100_000)

    openSetting()
    compose.onNode(isToggleable()).performClick()
    waitFor("turning off shown", 1) { shown("Turning off") }
    capture("turning-off")
    waitFor("off") { session.state.value.pureLightning.status?.state == State.OFF }
    waitFor("money back", 2) {
      session.state.value.balance?.let { it.channelSat == 0L && it.confirmedSat > 0 } == true
    }
    leaveSettings()
    capture("off")
    // Moving money in and out of the channel is not a payment.
    assertEquals(setOf(payment.id, withdrawal.id),
      session.state.value.activity.filter { it.kind == "send" || it.kind == "exit" }.map { it.id }.toSet())
  }

  private fun openSetting() {
    compose.onNodeWithContentDescription("Settings").performClick()
    waitFor("setting listed", 1) { shown("Pure Lightning") }
    compose.onNodeWithText("Pure Lightning").performScrollTo().performClick()
  }

  private fun leaveSettings() {
    repeat(2) { compose.onNodeWithContentDescription("Back").performClick() }
    waitFor("home shown", 1) { shown("Balance") }
  }

  private companion object { const val TAG = "PureLightningRegtest" }
}
