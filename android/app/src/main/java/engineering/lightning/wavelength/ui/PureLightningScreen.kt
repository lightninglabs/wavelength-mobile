package engineering.lightning.wavelength.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import engineering.lightning.wavelength.data.*
import engineering.lightning.wavewalletdk.client.AutomaticChannelStatus.State
import engineering.lightning.wavewalletdk.client.Balance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Explains Pure Lightning and turns it on or off. */
@Composable internal fun PureLightningScreen(
  feature: PureLightning,
  balance: Balance?,
  modifier: Modifier,
  change: suspend (Boolean) -> Unit,
) {
  val scope = rememberCoroutineScope()
  var changing by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }
  // The reminder needs the system's permission. A refusal costs the reminder
  // and nothing else.
  val reminders = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
  val submit: (Boolean) -> Unit = { enabled ->
    if (!changing) {
      changing = true
      error = null
      scope.launch {
        try {
          change(enabled)
          if (enabled && Build.VERSION.SDK_INT >= 33) reminders.launch(Manifest.permission.POST_NOTIFICATIONS)
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (failure: Exception) {
          error = failure.message ?: "Couldn’t change this setting. Try again."
        } finally {
          changing = false
        }
      }
    }
  }
  val status = feature.status
  FundPage(modifier) {
    when {
      feature.on || feature.turningOff -> {
        WalletToggle("Pure Lightning", feature.on, !changing, submit)
        HorizontalDivider()
        if (feature.row(balance) == PureLightningRow.Failed) {
          Title("Pure Lightning isn’t set up")
          Text("Setup didn’t finish. Your balance hasn’t changed.")
          Detail("You can still send and receive as usual.")
          if (!status?.lastError.isNullOrEmpty()) DetailSection("Technical details") {
            Text(status.lastError, style = MaterialTheme.typography.bodySmall)
          }
          WalletButton("Try again", !changing) { submit(true) }
        } else {
          StatusLine(statusText(feature), status?.state !in Settled)
          Detail(SmallUseCost)
        }
      }
      status != null && balance != null && balance.confirmedSat < status.requiredBalanceSat -> {
        Title("You need a little more balance")
        Text("Pure Lightning needs at least ${sats(status.requiredBalanceSat)} in your wallet.")
        SettingsValue("Your balance", sats(balance.confirmedSat))
        Detail("You can still send and receive as usual.")
      }
      else -> {
        Title("Send small amounts without provider credit")
        Detail("Up to half of your balance is set up for Lightning. It still counts as your balance. You can keep using your wallet while it sets up.")
        Detail(SmallUseCost)
        WalletButton("Upgrade", !changing && status != null) { submit(true) }
      }
    }
    error?.let { Detail(it) }
  }
}

/** The provider can't hold less than 1,000 sats, so the wallet rounds up a smaller share when it takes the rest back. */
private const val SmallUseCost =
  "If you use it but send less than 1,000 sats before a refresh or before you turn it off, you pay the difference."

/** States that need no progress indicator: done, or waiting for something else. */
private val Settled = setOf(State.READY, State.WAITING_FOR_FUNDS, State.WAITING_FOR_REFRESH, State.NEEDS_BALANCE)

private fun statusText(feature: PureLightning) = when (feature.status?.state) {
  State.READY -> "Ready"
  State.WAITING_FOR_FUNDS -> "Starts after your funds confirm"
  State.WAITING_FOR_REFRESH -> "Starts after your balance refreshes"
  State.NEEDS_BALANCE -> "Starts when your balance reaches ${sats(feature.status.requiredBalanceSat)}"
  State.REFRESHING, State.RETRYING -> if (feature.turningOff) "Turning off" else "Your balance is refreshing"
  State.MOVING_ON_CHAIN -> "Part of your balance is moving on-chain"
  State.TURNING_OFF -> "Turning off"
  State.OFF, State.SETTING_UP, null -> "Setting up"
}

@Composable private fun Title(text: String) =
  Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)

@Composable private fun Detail(text: String) =
  Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The offer on the home screen, shown until the user answers it once. */
@Composable internal fun PureLightningOfferCard(learnMore: () -> Unit, dismiss: () -> Unit) =
  WalletNotice("Upgrade to Pure Lightning", "Send small amounts without provider credit.") {
    TextButton(learnMore) { Text("Learn more") }
    TextButton(dismiss) { Text("Not now", color = MaterialTheme.colorScheme.onSurfaceVariant) }
  }

/** Says what the wallet is doing while Pure Lightning is not simply working. */
@Composable internal fun PureLightningHomeRow(row: PureLightningRow, open: () -> Unit) {
  @Composable fun line(title: String, icon: ImageVector, status: String, pending: Boolean = false, amount: Long = 0) =
    Column(Modifier.testTag("wallet.pure-lightning").clickable(onClick = open)) {
      Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(title)
          CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
            LocalTextStyle provides MaterialTheme.typography.bodySmall) { StatusLine(status, pending) }
        }
        if (amount > 0) Text(sats(amount))
      }
      HorizontalDivider()
    }
  when (row) {
    PureLightningRow.SettingUp -> line("Pure Lightning", Icons.Outlined.Bolt, "Setting up", pending = true)
    is PureLightningRow.Waiting -> line("Pure Lightning", Icons.Outlined.Bolt, row.reason)
    PureLightningRow.Failed -> line("Pure Lightning", Icons.Outlined.Bolt, "Isn’t set up")
    is PureLightningRow.Refreshing ->
      line("Refresh", Icons.Outlined.Refresh, "In progress", pending = true, amount = row.amountSat)
    is PureLightningRow.MovingOnChain ->
      line("Moving on-chain", Icons.Outlined.Link, "In progress", pending = true, amount = row.amountSat)
  }
}

/** A quiet card for something the user may want to act on. */
@Composable internal fun WalletNotice(title: String, message: String, actions: @Composable RowScope.() -> Unit) {
  Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(15.dp))
    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(title, Modifier.semantics { heading() }, fontWeight = FontWeight.Medium)
    Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(Modifier.fillMaxWidth().offset(x = (-12).dp), content = actions)
  }
}
