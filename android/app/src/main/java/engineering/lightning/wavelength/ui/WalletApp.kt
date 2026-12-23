package engineering.lightning.wavelength.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ArrowOutward
import androidx.compose.material.icons.outlined.SouthWest
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Check
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import engineering.lightning.wavelength.data.*
import engineering.lightning.wavewalletdk.client.Entry
import java.time.Instant
import kotlinx.coroutines.launch
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun WalletApp(session: WalletSession, authenticate: (() -> Unit) -> Unit) {
  val state by session.state.collectAsStateWithLifecycle()
  key(state.network) {
    val activityScroll = key(state.history.sessionId) { rememberLazyListState() }
    var connection by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Crossfade(state.phase, label = "wallet phase") { phase ->
        when (phase) {
          WalletPhase.OPENING -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            WaveMark(Modifier.size(80.dp)); Spacer(Modifier.height(24.dp))
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
          }
          WalletPhase.BACKUP -> state.recoveryWords?.let { CreationBackup(it, session::acknowledgeBackup) }
          WalletPhase.SETUP -> Setup(session, state) { connection = true }
          WalletPhase.LOCKED -> Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            WaveMark(Modifier.size(80.dp)); Spacer(Modifier.height(32.dp))
            Text("Wavelength", style = MaterialTheme.typography.headlineMedium)
            Text(state.network.title, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            WalletButton("Unlock") { authenticate { session.open() } }
            Spacer(Modifier.height(24.dp)); NetworkControl(session, state)
            TextButton({ connection = true }) { Text("Connection") }
          }
          WalletPhase.ERROR -> Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.Center) {
            Text("Wallet unavailable", style = MaterialTheme.typography.headlineMedium)
            Text(state.error.orEmpty(), Modifier.padding(vertical = 24.dp))
            WalletButton("Try again") { session.retry() }
            NetworkControl(session, state); TextButton({ connection = true }) { Text("Connection") }
          }
          WalletPhase.OPEN -> WalletHome(session, state, activityScroll, authenticate)
        }
      }
      if (state.error != null && state.phase == WalletPhase.OPEN) AlertDialog(onDismissRequest = session::dismissError,
        title = { Text("Wallet") }, text = { Text(state.error.orEmpty()) }, confirmButton = { TextButton(session::dismissError) { Text("OK") } })
    }
    if (connection) ModalBottomSheet(onDismissRequest = { connection = false }, containerColor = MaterialTheme.colorScheme.background) {
      Text("Connection", Modifier.padding(horizontal = 24.dp, vertical = 16.dp), style = MaterialTheme.typography.titleLarge)
      ConnectionScreen(session, state)
    }
  }
}

@Composable private fun Setup(session: WalletSession, state: WalletUiState, connection: () -> Unit) {
  var restore by remember { mutableStateOf(false) }
  val words = remember { androidx.compose.foundation.text.input.TextFieldState() }
  if (restore) SensitiveScreen()
  Column(Modifier.fillMaxSize().systemBarsPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
    Spacer(Modifier.weight(1f)); WaveMark(Modifier.size(80.dp))
    Text("Wavelength", fontSize = 36.sp)
    Text(state.network.title, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.weight(1f))
    if (restore) WalletField("Recovery words", words)
    WalletButton(if (restore) "Restore wallet" else "Create wallet", !restore || words.text.toString().trim().split(Regex("\\s+")).size == 24) {
      session.open(create = true, mnemonic = if (restore) words.text.toString().trim().split(Regex("\\s+")) else emptyList())
    }
    TextButton({ restore = !restore }) { Text(if (restore) "Create a new wallet" else "Restore wallet") }
    NetworkControl(session, state)
    TextButton(connection) { Text("Connection") }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun WalletHome(
  session: WalletSession,
  state: WalletUiState,
  list: LazyListState,
  authenticate: (() -> Unit) -> Unit,
) {
  var stack by remember { mutableStateOf(listOf(WalletScreen.HOME)) }
  val screen = stack.last()
  var showsRefreshReceipt by remember { mutableStateOf(false) }
  val navigate: (WalletScreen) -> Unit = {
    if (it == WalletScreen.REFRESH) showsRefreshReceipt = false
    stack = stack + it
  }
  val back: () -> Unit = { if (stack.size > 1) stack = stack.dropLast(1) }
  var selected by remember { mutableStateOf<String?>(null) }
  var selectedRefresh by remember { mutableStateOf<CompletedRefresh?>(null) }
  val scope = rememberCoroutineScope()
  LaunchedEffect(state.phase, state.notificationTarget) {
    val target = state.notificationTarget
    if (state.phase == WalletPhase.OPEN && target != null) {
      selected = target; stack = listOf(WalletScreen.HOME,WalletScreen.ACTIVITY)
      session.consumeNotification()
    }
  }
  BackHandler(stack.size > 1, back)
  if (screen == WalletScreen.DIAGNOSTICS) { DiagnosticsApp(session, back); return }
  Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = {
    CenterAlignedTopAppBar(title = {
      if (screen != WalletScreen.HOME) Text(screen.title) else Row(verticalAlignment = Alignment.CenterVertically) {
        WaveMark(); Spacer(Modifier.width(8.dp)); Text("wavelength", fontSize = 21.sp, fontWeight = FontWeight.Medium)
      }
    }, navigationIcon = { if (stack.size > 1) IconButton(back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
      actions = { if (screen == WalletScreen.HOME) IconButton({ navigate(WalletScreen.SETTINGS) }) { Icon(Icons.Outlined.Settings, "Settings") } },
      colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
  }) { padding ->
    val page = Modifier.padding(padding)
    when (screen) {
      WalletScreen.SETTINGS -> { SettingsScreen(session, state, page, navigate, diagnostics = true); return@Scaffold }
      WalletScreen.CURRENCY -> { CurrencySettingsScreen(session, state.receivePreferences, page); return@Scaffold }
      WalletScreen.NOTIFICATIONS -> { NotificationsScreen(session, state, page); return@Scaffold }
      WalletScreen.RECOVERY -> { RecoveryMenu(session, page, navigate); return@Scaffold }
      WalletScreen.UNILATERAL -> { UnilateralScreen(session, state.network, page); return@Scaffold }
      WalletScreen.EXPORT -> { RecoveryExportScreen(session, page); return@Scaffold }
      WalletScreen.SWEEP -> { SweepScreen(session, state.network, page); return@Scaffold }
      WalletScreen.REFRESH -> { key(state.network) { RefreshScreen(session, state.network, page, showsRefreshReceipt) }; return@Scaffold }
      WalletScreen.REFRESH_DETAIL -> {
        selectedRefresh?.let { receipt ->
          FundPage(page) {
            Amount(receipt.amountSat)
            Text("Complete")
            Text(refreshTime(receipt), color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        return@Scaffold
      }
      WalletScreen.EXIT -> { CooperativeExitScreen(session, state.network, page); return@Scaffold }
      WalletScreen.SECURITY -> { SecurityScreen(session, state, page, authenticate); return@Scaffold }
      WalletScreen.PURE_LIGHTNING -> {
        PureLightningScreen(state.pureLightning, state.balance, page, session::setPureLightning)
        return@Scaffold
      }
      WalletScreen.CREDIT -> { CreditScreen(state, page); return@Scaffold }
      WalletScreen.CONNECTION -> { ConnectionScreen(session, state, page); return@Scaffold }
      WalletScreen.ACTIVITY -> {
        val entry = state.activity.firstOrNull { it.id == selected } ?: state.notificationEntry?.takeIf { it.id == selected }
        entry?.let { ActivityDetails(it, page, state.activity, state.network, state.settings.endpoints.esplora,
          session.receiveFiatAmount(it.id)) }
        return@Scaffold
      }
      else -> Unit
    }
    val history = state.history
    val entries = remember(history, state.completedRefreshes) { activityItems(history, state.completedRefreshes) }
    LazyColumn(
      Modifier.fillMaxSize().padding(padding).testTag("activity.list")
        .activityBottomPull(list, history.nextCursor != null && !history.loading, session::loadOlderActivity),
      state = list, contentPadding = PaddingValues(24.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp)) {
      item(key = "wallet.balance") {
        Text("Balance", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        val balance = state.balance
        if (balance == null) CircularProgressIndicator(Modifier.padding(vertical = 20.dp).size(24.dp), strokeWidth = 2.dp)
        else {
          Amount(balance.totalSat)
          if (balance.pendingSat > 0) Text("${sats(balance.pendingSat)} pending", color = MaterialTheme.colorScheme.onSurfaceVariant)
          state.pureLightning.balanceNote(balance)?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Spacer(Modifier.height(24.dp))
      }
      item(key = "wallet.actions") { PaymentActions(session, state) }
      state.balance?.takeIf { it.creditAvailableSat > 0 || it.creditReservedSat > 0 }?.let { balance ->
        item(key = "wallet.credit") {
          HorizontalDivider(); Spacer(Modifier.height(16.dp))
          Row(Modifier.fillMaxWidth().clickable { navigate(WalletScreen.CREDIT) }.heightIn(min = 44.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Credit"); Text(sats(balance.creditAvailableSat))
          }
          Text("Provider-held", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Spacer(Modifier.height(16.dp)); HorizontalDivider()
        }
      }
      if (state.recoverableSat > 0) item(key = "wallet.recovery") {
        TextButton({ navigate(WalletScreen.REFRESH) }) { Text("Recovery available · ${sats(state.recoverableSat)}") }
      }
      val pureLightningRow = state.pureLightning.row(state.balance)
      if (state.pureLightning.showsOffer(state.balance)) item(key = "wallet.pure-lightning-offer") {
        PureLightningOfferCard({ navigate(WalletScreen.PURE_LIGHTNING) }, session::dismissPureLightningOffer)
      }
      if (pureLightningRow is PureLightningRow.MovingOnChain) item(key = "wallet.moving-on-chain") {
        WalletNotice("Part of your balance is moving on-chain",
          "It wasn’t refreshed in time. This can take a few days. Open Wavelength now and then so it can finish.") {
          TextButton({ navigate(WalletScreen.PURE_LIGHTNING) }) { Text("Details") }
        }
      }
      item(key = "wallet.activity") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text("Activity", Modifier.semantics { heading() }, fontSize = 24.sp, fontWeight = FontWeight.Medium)
          TextButton({ scope.launch { session.refresh() } }) { Text("Reload") }
        }
      }
      pureLightningRow?.let { row ->
        item(key = "wallet.pure-lightning") { PureLightningHomeRow(row) { navigate(WalletScreen.PURE_LIGHTNING) } }
      }
      state.refreshAmountSat?.let { amount ->
        item(key = "wallet.refresh-operation") {
          Column(Modifier.testTag("wallet.refresh.active")) {
            SettingsNavigation("Refresh", Icons.Outlined.Refresh, if (amount > 0) sats(amount) else "") {
              showsRefreshReceipt = true
              stack = stack + WalletScreen.REFRESH
            }
            Text(state.refreshStatus, Modifier.padding(start = 36.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
          }
        }
      }
      items(entries, key = { it.key }) { item ->
        when (item) {
          is ActivityItem.Payment -> ActivityRow(item.entry) { selected = item.entry.id; navigate(WalletScreen.ACTIVITY) }
          is ActivityItem.Refresh -> ActivityLine(Icons.Outlined.Refresh, "Refresh", sats(item.receipt.amountSat),
            "Complete", refreshTime(item.receipt)) {
            selectedRefresh = item.receipt
            navigate(WalletScreen.REFRESH_DETAIL)
          }
        }
        HorizontalDivider()
      }
      item(key = "wallet.activity-footer") { ActivityFooter(history, entries.isEmpty() && state.refreshAmountSat == null, session::loadOlderActivity) }
    }
  }
}

@Composable private fun ActivityFooter(history: ActivityHistoryState, empty: Boolean, load: () -> Unit) {
  Column(
    Modifier.fillMaxWidth().heightIn(min = 48.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    when {
      history.loading || (!history.loaded && !history.failed) -> {
        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        Text(if (history.loaded) "Loading older activity" else "Loading activity", style = MaterialTheme.typography.bodySmall)
      }
      history.failed || history.nextCursor != null -> {
        if (history.failed) {
          Text(if (history.loaded) "Couldn’t load older activity" else "Couldn’t load activity")
        }
        TextButton(onClick = load, modifier = Modifier.testTag("activity.loadOlder")) {
          Text(if (history.failed) "Retry" else "Load older activity")
        }
      }
      else -> Text(if (empty) "No activity" else "End of activity", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

@Composable private fun ActivityRow(entry: Entry, onClick: () -> Unit) {
  val awaiting = entry.awaitingPayment || (entry.kind == "receive" && entry.failureCode == "expired")
  val prefix = if (awaiting || (entry.incoming && entry.status == "pending")) "" else if (entry.incoming) "+" else "−"
  ActivityLine(if (entry.incoming) Icons.Outlined.SouthWest else Icons.Outlined.ArrowOutward,
    entry.title, prefix + sats(abs(entry.amountSat)), entry.statusLabel, activityTime(entry.createdAt), awaiting, onClick)
}

private fun refreshTime(receipt: CompletedRefresh): String =
  receipt.completedAtUnix?.let { activityTime(Instant.ofEpochSecond(it).toString()) } ?: "Date unavailable"

@Composable private fun ActivityLine(
  icon: ImageVector, title: String, amount: String, status: String, time: String,
  mutedAmount: Boolean = false, onClick: () -> Unit,
) {
  Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    Icon(icon, null, Modifier.size(24.dp))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, Modifier.weight(1f), maxLines = 1)
        Text(amount, color = if (mutedAmount) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
      }
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        Text(time, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
      }
    }
  }
}

@Composable fun ActivityDetails(entry: Entry, modifier: Modifier = Modifier, entries: List<Entry> = emptyList(),
  network: WalletNetwork = WalletNetwork.SIGNET, explorer: String = "", fiatAmount: FiatRequestAmount? = null) {
  val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
  Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
    Amount(abs(entry.amountSat)); Text(entry.statusLabel)
    if (entry.note.isNotEmpty()) Text(entry.note)
    Text(activityTime(entry.createdAt), color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (entry.feeSat > 0) CopyRow("Fee", sats(entry.feeSat))
    if (entry.failureReason.isNotBlank()) Text(paymentFailure(entry.failureReason))
    PendingRequest(entry)
    DetailSection {
      entries.filter { it.creditTopup && entry.kind == "send" && !entry.creditTopup &&
        entry.paymentHash.isNotEmpty() && it.paymentHash == entry.paymentHash }.forEach { topup ->
        DetailSection("Credit top-up · ${sats(abs(topup.amountSat))}") {
          Text(topup.statusLabel, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      if (fiatAmount != null) {
        SettingsValue("Requested amount", fiatAmount.formatted())
        YadioRateCredit()
      }
      SettingsValue("Network", entry.rail)
      if (entry.counterparty.isNotBlank()) CopyRow("Destination", entry.counterparty)
      entry.progress?.let { detail ->
        SettingsValue("Phase", entry.statusLabel)
        if (detail.txid.isNotEmpty()) {
          CopyRow("Transaction", detail.txid)
          val base = explorer.trimEnd('/').removeSuffix("/api").ifBlank { when (network) {
            WalletNetwork.MAINNET -> "https://mempool.space"
            WalletNetwork.SIGNET -> "https://mempool.space/signet"
            WalletNetwork.TESTNET -> "https://mempool.space/testnet"
            WalletNetwork.REGTEST -> ""
          } }
          if (base.isNotEmpty()) TextButton({ uriHandler.openUri("$base/tx/${android.net.Uri.encode(detail.txid)}") }) { Text("View transaction") }
        }
        if (detail.preimage.isNotEmpty()) CopyRow("Payment proof", detail.preimage)
      }
      entry.progress?.paymentHash?.takeIf { it.isNotEmpty() }?.let { CopyRow("Payment hash", it) }
      entry.request?.lightningInvoice?.takeIf { it.isNotEmpty() }?.let { CopyRow("Invoice", it) }
      entry.request?.onchainAddress?.takeIf { it.isNotEmpty() }?.let { CopyRow("Bitcoin address", it) }
      if (entry.failureReason.isNotEmpty()) CopyRow("Status details", entry.failureReason)
    }
  }
}

@Composable fun CopyRow(label: String, value: String) {
  val clipboard = LocalClipboardManager.current
  var copied by remember(value) { mutableStateOf(false) }
  LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1400); copied = false } }
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      SelectionContainer { Text(value, style = MaterialTheme.typography.bodyMedium,
        maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
    }
    IconButton({ clipboard.setText(AnnotatedString(value)); copied = true }) {
      Icon(if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
        if (copied) "Copied" else "Copy $label", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}
