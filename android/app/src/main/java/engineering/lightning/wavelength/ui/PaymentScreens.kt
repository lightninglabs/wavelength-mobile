package engineering.lightning.wavelength.ui

import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.outlined.Bolt
import engineering.lightning.wavewalletdk.client.PrepareSendResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowOutward
import androidx.compose.material.icons.outlined.SouthWest
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import engineering.lightning.wavelength.data.*
import engineering.lightning.wavewalletdk.client.InvoiceDetails
import engineering.lightning.wavewalletdk.client.Entry
import kotlin.math.roundToInt
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val PaymentBodyFraction = .95f

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun PaymentDragHandle() {
  val safeTop = WindowInsets.safeDrawing
  BottomSheetDefaults.DragHandle(modifier = Modifier.layout { measurable, constraints ->
    val handle = measurable.measure(constraints)
    val padding = paymentHandleTopPadding(constraints.maxHeight - handle.height, safeTop.getTop(this))
    layout(handle.width, handle.height + padding) { handle.placeRelative(0, padding) }
  })
}

// At rest, the gap above the sheet and the handle padding together cover the
// top inset. The gap is the 5% of the remaining body space the sheet leaves
// unused. Compute the padding from the viewport so dragging cannot resize it.
internal fun paymentHandleTopPadding(bodySpace: Int, safeTop: Int): Int {
  val inset = safeTop.coerceAtMost(bodySpace)
  val gapAtInset = ((bodySpace - inset) * (1f - PaymentBodyFraction) / PaymentBodyFraction).roundToInt()
  return (inset - gapAtInset).coerceAtLeast(0)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun PaymentActions(session: WalletSession, state: WalletUiState) {
  var screen by remember { mutableStateOf<String?>(null) }
  val payment by session.payments.state.collectAsStateWithLifecycle()
  var separate by remember { mutableStateOf(false) }
  val ready = state.info?.serverConnected == true
  Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f)) {
      Button({ session.payments.clearPresentation(); screen = "Send" }, Modifier.fillMaxWidth().height(54.dp),
        enabled = ready, shape = androidx.compose.foundation.shape.RoundedCornerShape(15.dp)) {
        Icon(Icons.Outlined.ArrowOutward, null, Modifier.size(19.dp)); Spacer(Modifier.width(7.dp)); Text("Send")
      }
    }
    Column(Modifier.weight(1f)) {
      Button({ session.payments.clearPresentation(); screen = "Receive" }, Modifier.fillMaxWidth().height(54.dp),
        enabled = ready, shape = androidx.compose.foundation.shape.RoundedCornerShape(15.dp),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface)) {
        Icon(Icons.Outlined.SouthWest, null, Modifier.size(19.dp)); Spacer(Modifier.width(7.dp)); Text("Receive")
      }
    }
  }
  if (!ready) Text("Connecting", Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
  if (payment.pending != null || payment.blocked) TextButton({ screen = if (payment.pending?.kind == "receive") "Receive" else "Send" }) {
    Text(if (payment.pending?.kind == "receive") "Checking request" else "Checking payment")
  }
  if (separate) AlertDialog(onDismissRequest = { separate = false },
    title = { Text("Original payment is unconfirmed") },
    text = { Text("It may still complete. Keep it in Payment checks and review a separate payment?") },
    confirmButton = { TextButton({ separate = false; session.payments.startSeparatePayment(); screen = "Send" }) { Text("Review separate payment") } },
    dismissButton = { TextButton({ separate = false }) { Text("Cancel") } })
  if (screen != null) {
    val dismiss = {
      if (!payment.busy) {
        if (screen == "Send") session.payments.clearPresentation()
        screen = null
      }
    }
    ModalBottomSheet(onDismissRequest = dismiss,
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      dragHandle = { PaymentDragHandle() },
      contentWindowInsets = { BottomSheetDefaults.windowInsets.only(WindowInsetsSides.Bottom) },
      containerColor = MaterialTheme.colorScheme.background, sheetGesturesEnabled = !payment.busy,
      properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !payment.busy)) {
      BackHandler(payment.busy) {}
      Column(Modifier.fillMaxWidth().fillMaxHeight(PaymentBodyFraction).imePadding()) {
        Box(Modifier.fillMaxWidth().height(64.dp)) {
          Text(screen!!, Modifier.align(Alignment.Center), style = MaterialTheme.typography.titleMedium)
        }
        if (screen == "Receive" && payment.pending == null && !payment.blocked) {
          ReceiveScreen(payment, state.activity, session.payments::receive, session.payments::deposit,
            preferences = state.receivePreferences, savedFiat = session::receiveFiatAmount)
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
          when {
            payment.pending != null || payment.blocked -> {
              payment.pending?.let {
                if (it.balanceSweep && it.recipientSat == null) Text("Balance debit")
                Amount(it.recipientSat ?: it.amountSat)
              }
              StatusLine(if (payment.pending?.kind == "receive") "Checking request" else "Checking payment", true)
              Text("Check Activity before trying again.", color = MaterialTheme.colorScheme.onSurfaceVariant)
              payment.error?.let { PaymentError(it) }
              if (payment.pending?.let { it.kind == "send" && it.checks >= 2 } == true) {
                TextButton({ separate = true }) { Text("Review a separate payment") }
              }
              WalletButton("Check status", !payment.busy) { session.scope.launchRefresh(session) }
            }
            else -> SendScreen(session, payment, state)
          }
        }
      }
    }
  }
}

private fun kotlinx.coroutines.CoroutineScope.launchRefresh(session: WalletSession) {
  launch { session.refresh() }
}

@Composable private fun SendScreen(session: WalletSession, payment: PaymentUiState, wallet: WalletUiState) {
  val invoice = rememberTextFieldState()
  val note = rememberTextFieldState()
  val amounts = remember(invoice.text.toString()) { SendAmounts() }
  BackHandler(payment.quote != null && !payment.busy) { session.payments.clearPresentation() }
  when {
    payment.result != null -> {
      val entry = wallet.activity.firstOrNull { it.id == payment.result.id } ?: payment.result
      Amount(kotlin.math.abs(entry.amountSat))
      StatusLine(entry.statusLabel, entry.showsProgress)
    }
    payment.quote != null -> {
      val quote = payment.quote
      if (payment.balanceSweep && !quote.feeKnown) Text("Balance debit")
      Amount(if (payment.balanceSweep && quote.feeKnown) quote.amountSat - quote.expectedFeeSat else quote.amountSat)
      payment.quotedFiat?.let {
        Text("≈ ${it.formatted()} when quoted", color = MaterialTheme.colorScheme.onSurfaceVariant)
        YadioRateCredit()
      }
      Text(quote.invoiceDescription.ifEmpty { quote.destinationSummary }, color = MaterialTheme.colorScheme.onSurfaceVariant)
      HorizontalDivider()
      ReceiptRow("Fee", if (quote.feeKnown) sats(quote.expectedFeeSat) else "Unavailable")
      quote.creditPreview?.let { credit ->
        if (credit.creditAppliedSat > 0) ReceiptRow("Credit used", sats(credit.creditAppliedSat))
        if (credit.creditTopupSat > 0) ReceiptRow("Credit top-up", sats(credit.creditTopupSat))
      }
      if (quote.totalOutflowKnown || quote.feeKnown) ReceiptRow(if (quote.creditPreview == null) "Total" else "Balance debit", sats(quote.expectedTotalOutflowSat))
      HorizontalDivider()
      DetailSection {
        CopyRow("Destination", quote.destinationSummary)
        SettingsValue("Network", if (quote.rail == "onchain") "On-chain" else "Lightning")
      }
      if (quote.warning.isNotEmpty()) Text(quote.warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      WalletButton(if (payment.busy) "Sending…" else "Confirm", !payment.busy) { session.payments.send() }
      TextButton({ session.payments.clearPresentation() }, enabled = !payment.busy) { Text("Edit") }
    }
    payment.busy -> StatusLine("Preparing payment", true)
    else -> SendDraft(invoice, note, wallet.network, amounts, session.client::decodeInvoice,
      session.payments::maximumQuote, preferences = wallet.receivePreferences) { amount, fee, quote, fiat ->
      if (quote != null) session.payments.reviewMaximum(quote)
      else session.payments.prepare(invoice.text.toString(), note.text.toString(), amount, maxFeeSat = fee, fiatAmount = fiat)
    }
  }
  payment.error?.let { PaymentError(it) }
}

internal class SendAmounts {
  val amount = TextFieldState()
  val fee = TextFieldState()
  var maximum by mutableStateOf(false)
  var currencyOverride by mutableStateOf<ReceiveCurrency?>(null)
  private val fiatDrafts = mutableMapOf<ReceiveCurrency, TextFieldState>()

  /** Preserve independently typed amounts when switching currencies or editing a quote. */
  fun inputFor(currency: ReceiveCurrency): TextFieldState =
    if (currency == ReceiveCurrency.SATS) amount else fiatDrafts.getOrPut(currency) { TextFieldState() }
}

@Composable internal fun SendDraft(
  invoice: TextFieldState, note: TextFieldState, network: WalletNetwork, amounts: SendAmounts,
  decode: suspend (String, String) -> InvoiceDetails,
  calculateMaximum: suspend (SendTerms) -> PrepareSendResult,
  preferences: ReceivePreferences = ReceivePreferences(),
  loadRates: suspend (ReceiveCurrency) -> YadioRateTable? = ::loadFiatRates,
  onReview: (Long, Long, PrepareSendResult?, FiatRequestAmount?) -> Unit,
) {
  val clipboard = LocalClipboardManager.current
  val scope = rememberCoroutineScope()
  var refreshingQuote by remember { mutableStateOf(false) }
  val raw = invoice.text.toString().trim()
  val parsed = remember(raw) { runCatching { SendDestination.parse(raw) } }
  val dest = parsed.getOrNull()
  var details by remember(raw, network) { mutableStateOf<InvoiceDetails?>(null) }
  var failure by remember(raw, network) { mutableStateOf<String?>(null) }
  LaunchedEffect(raw, network) {
    if (dest?.lightning == true && !isLnurl(raw)) try { details = decode(dest.value, network.wire) }
    catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (e: Exception) { failure = e.message }
  }
  val decoded = details
  if (decoded == null) {
    WalletField("Invoice or Bitcoin address", invoice, placeholder = "Scan or paste",
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      ScanInvoiceButton(network, enabled = true) { value -> invoice.edit { replace(0, length, value) } }
      TextButton({ invoice.edit { replace(0, length, clipboard.getText()?.text.orEmpty()) } }) { Text("Paste") }
    }
    if (isLnurl(raw)) {
      val context = androidx.compose.ui.platform.LocalContext.current
      WalletButton("Open Lightning request") {
        val link = if (':' in raw) raw else "lightning:$raw"
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link))
          .setClass(context, engineering.lightning.wavelength.CheckoutActivity::class.java)
        context.startActivity(intent)
      }
      return
    }
    if (raw.isNotBlank()) (parsed.exceptionOrNull()?.message ?: failure)?.let {
      Text(paymentFailure(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  } else {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("Invoice", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Outlined.Bolt, null)
        Text(decoded.description.ifBlank { "Lightning payment" }, Modifier.weight(1f), maxLines = 2)
        TextButton({ invoice.edit { replace(0, length, "") } }, enabled = !refreshingQuote) { Text("Change") }
      }
    }
  }
  val fixed = decoded?.amountSat ?: dest?.requestedSat
  val canChooseCurrency = decoded != null && fixed == null && preferences.provider == RateProvider.YADIO
  val currency = if (canChooseCurrency) amounts.currencyOverride ?: preferences.effectiveCurrency else ReceiveCurrency.SATS
  val usesFiat = currency != ReceiveCurrency.SATS && !amounts.maximum
  val field = amounts.inputFor(currency)
  val fiatInput = field.text.toString()
  val original = if (usesFiat) currency.parse(fiatInput, Locale.getDefault()) else null
  var rates by remember(raw) { mutableStateOf<YadioRateTable?>(null) }
  var loadingRates by remember(raw) { mutableStateOf(false) }
  var rateRetry by remember(raw) { mutableIntStateOf(0) }
  var reviewUpdatedRate by remember(currency, fiatInput) { mutableStateOf(false) }
  LaunchedEffect(usesFiat, rateRetry, raw) {
    if (usesFiat) {
      loadingRates = true
      rates = loadRates(currency)
      loadingRates = false
    } else {
      loadingRates = false
    }
  }
  val entered = if (usesFiat) original?.let { rates?.satoshis(it) } else wholeSats(amounts.amount.text.toString())
  val ready = dest != null && (!dest.lightning || decoded != null)
  val maxFee = if (dest?.lightning != true || amounts.fee.text.isEmpty() || amounts.fee.text.toString() == "0") 0L else wholeSats(amounts.fee.text.toString())
  val terms = if (ready && amounts.maximum && fixed == null && maxFee != null)
    SendTerms(dest, 0, true, maxFee, note.text.toString().trim()) else null
  var attempt by remember(terms) { mutableIntStateOf(0) }
  var maximumQuote by remember(terms, attempt) { mutableStateOf<PrepareSendResult?>(null) }
  var quoteError by remember(terms, attempt) { mutableStateOf<String?>(null) }
  LaunchedEffect(terms, attempt) {
    if (terms != null) try {
      delay(300)
      maximumQuote = calculateMaximum(terms)
    }
    catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (e: Exception) { quoteError = e.message ?: "Quote unavailable" }
  }
  if (fixed != null) Amount(fixed)
  else if (dest?.lightning != true || decoded != null) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      if (!amounts.maximum) {
        AmountInput(field, currency = currency, enabled = !refreshingQuote, onCurrencySelected = if (canChooseCurrency) {
          { amounts.currencyOverride = it }
        } else null)
        if (usesFiat) when {
          loadingRates || refreshingQuote -> StatusLine("Loading exchange rate", true)
          entered != null -> {
            Text("≈ ${sats(entered)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            YadioRateCredit()
            if (reviewUpdatedRate) Text("Rate updated. Review the amount.", style = MaterialTheme.typography.bodySmall)
          }
          rates?.price(currency) == null -> {
            Text("Exchange rate unavailable", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row {
              TextButton({ rateRetry++ }) { Text("Retry") }
              TextButton({ amounts.currencyOverride = ReceiveCurrency.SATS }) { Text("Use sats") }
            }
          }
          fiatInput.isNotEmpty() -> Text("Enter a valid amount worth at least 1 sat.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      } else {
        val quote = maximumQuote
        when {
          quote != null -> {
            if (quote.rail == "onchain" && !quote.feeKnown) Text("Balance debit")
            Amount(if (quote.rail == "onchain" && quote.feeKnown) quote.amountSat - quote.expectedFeeSat else quote.amountSat)
          }
          quoteError != null -> { PaymentError(quoteError!!); TextButton({ attempt++ }) { Text("Try again") } }
          terms != null -> StatusLine("Calculating…", true)
          else -> Text("Add a destination and valid fee to calculate the amount.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      WalletToggle("Use available balance", amounts.maximum, !refreshingQuote) { amounts.maximum = it }
    }
  }
  DetailSection("Options") {
    WalletField("Note", note, placeholder = "Optional")
    if (dest?.lightning == true) WalletField("Maximum fee (sats)", amounts.fee, placeholder = "Automatic",
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
  }
  val amountReady = fixed != null || if (amounts.maximum) maximumQuote != null
    else entered != null && (!usesFiat || !loadingRates)
  WalletButton("Review", ready && maxFee != null && amountReady && !refreshingQuote) {
    if (original != null && rates?.freshAt(System.currentTimeMillis()) != true) {
      val reviewedNote = note.text.toString()
      val reviewedFee = amounts.fee.text.toString()
      val reviewedCurrency = amounts.currencyOverride
      refreshingQuote = true
      scope.launch {
        try {
          val updated = loadRates(original.currency)
          rates = updated
          val refreshed = updated?.satoshis(original) ?: return@launch
          // Keep Review tied to the draft the user saw before the rate check.
          if (invoice.text.toString().trim() != raw || field.text.toString() != fiatInput ||
            amounts.maximum || amounts.currencyOverride != reviewedCurrency ||
            note.text.toString() != reviewedNote || amounts.fee.text.toString() != reviewedFee
          ) return@launch
          if (refreshed == entered) {
            onReview(refreshed, maxFee!!, null, original)
          } else {
            reviewUpdatedRate = true
          }
        } finally {
          refreshingQuote = false
        }
      }
    } else {
      onReview(if (fixed != null || amounts.maximum) 0 else entered!!, maxFee!!, maximumQuote, original)
    }
  }
}

@Composable internal fun AmountInput(amount: TextFieldState, focus: FocusRequester? = null,
  currency: ReceiveCurrency = ReceiveCurrency.SATS, enabled: Boolean = true,
  onCurrencySelected: ((ReceiveCurrency) -> Unit)? = null) {
  val centered = focus != null
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (!centered) {
      Text("Amount", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val amountStyle = MaterialTheme.typography.displayLarge.copy(fontSize = 54.sp,
      letterSpacing = (-2).sp, color = MaterialTheme.colorScheme.onSurface,
      textAlign = if (centered) TextAlign.Center else TextAlign.Start)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (centered) Arrangement.Center else Arrangement.Start,
      verticalAlignment = Alignment.CenterVertically) {
      val fieldWidth = if (focus == null) Modifier.weight(1f) else
        Modifier.weight(1f, fill = false).width(IntrinsicSize.Min).focusRequester(focus)
      BasicTextField(state = amount, enabled = enabled,
        modifier = fieldWidth.semantics { contentDescription = "Amount (${currency.code})" },
        lineLimits = TextFieldLineLimits.SingleLine, keyboardOptions = KeyboardOptions(
          keyboardType = if (currency.fractionDigits == 0) KeyboardType.Number else KeyboardType.Decimal),
        textStyle = amountStyle, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), decorator = { field ->
          Box {
            if (amount.text.isEmpty()) Text("0", style = amountStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            field()
          }
        })
      if (onCurrencySelected != null) {
        CurrencyMenu(currency, enabled, onCurrencySelected)
      } else {
        Text(currency.code, Modifier.padding(start = if (centered) 8.dp else 0.dp), fontSize = 22.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}

/** Loads a reference rate independently of the wallet or a payment request. */
private suspend fun loadFiatRates(currency: ReceiveCurrency): YadioRateTable? = try {
  YadioRates.table(currency)
} catch (error: CancellationException) {
  throw error
} catch (_: Exception) {
  null
}

@Composable internal fun ColumnScope.ReceiveScreen(
  payment: PaymentUiState,
  activity: List<Entry>,
  receive: (Long, String, FiatRequestAmount?) -> Unit,
  deposit: () -> Unit,
  preferences: ReceivePreferences = ReceivePreferences(),
  savedFiat: (String) -> FiatRequestAmount? = { null },
  loadRates: suspend (ReceiveCurrency) -> YadioRateTable? = ::loadFiatRates,
) {
  val drafts = remember { mutableMapOf<ReceiveCurrency, TextFieldState>() }
  var selectedCurrency by remember(preferences) { mutableStateOf(preferences.effectiveCurrency) }
  val amount = drafts.getOrPut(selectedCurrency) { TextFieldState() }
  val note = rememberTextFieldState()
  val focus = remember { FocusRequester() }
  val focusManager = LocalFocusManager.current
  val scope = rememberCoroutineScope()
  var onchain by remember { mutableStateOf(false) }
  val currentEntry = activity.firstOrNull {
    it.id == payment.result?.id || (payment.request.isNotEmpty() && it.request?.onchainAddress == payment.request)
  } ?: payment.result
  val hasRequest = payment.request.isNotEmpty()
  val usesFiat = selectedCurrency != ReceiveCurrency.SATS
  val input = amount.text.toString()
  val original = selectedCurrency.parse(input, Locale.getDefault())
  var rates by remember { mutableStateOf<YadioRateTable?>(null) }
  var loadingRates by remember { mutableStateOf(false) }
  var refreshingQuote by remember { mutableStateOf(false) }
  var retry by remember { mutableIntStateOf(0) }
  var changedQuote by remember(selectedCurrency, input) { mutableStateOf(false) }
  val amountSat = if (usesFiat) original?.let { rates?.satoshis(it) }
    else input.toLongOrNull()?.takeIf { it in 1..MAX_SAT }
  val enabled = !payment.busy && !refreshingQuote
  val needsRates = !hasRequest && !onchain && usesFiat

  LaunchedEffect(needsRates, retry) {
    if (needsRates) {
      loadingRates = true
      rates = loadRates(selectedCurrency)
      loadingRates = false
    } else {
      loadingRates = false
    }
  }

  Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(24.dp)) {
    if (hasRequest) {
      val fiat = currentEntry?.let { savedFiat(it.id) }
      if (!onchain && currentEntry != null && currentEntry.amountSat > 0) {
        Amount(currentEntry.amountSat)
        if (fiat != null) {
          Text("≈ ${fiat.formatted()} when created", color = MaterialTheme.colorScheme.onSurfaceVariant)
          YadioRateCredit()
        }
      }
      StatusLine(currentEntry?.statusLabel ?: "Waiting for payment", currentEntry?.showsProgress == true)
      if (currentEntry?.awaitingPayment != false) {
        RequestCard(payment.request, showAddress = onchain)
        if (!onchain) DetailSection {
          if (fiat != null) SettingsValue("Requested amount", fiat.formatted())
          CopyRow("Invoice", payment.request)
        }
      }
    } else {
      SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf("Lightning", "On-chain").forEachIndexed { index, label ->
          SegmentedButton(selected = onchain == (index == 1), onClick = {
            onchain = index == 1
            if (onchain) focusManager.clearFocus()
          }, enabled = enabled, shape = SegmentedButtonDefaults.itemShape(index, 2)) { Text(label) }
        }
      }
      if (!onchain) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          AmountInput(amount, focus, selectedCurrency, enabled,
            onCurrencySelected = if (preferences.provider == RateProvider.YADIO) {
              { selectedCurrency = it }
            } else null)
          if (usesFiat) when {
            loadingRates || refreshingQuote -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            amountSat != null -> {
              Text("≈ ${sats(amountSat)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
              YadioRateCredit()
              if (changedQuote) Text("Rate updated. Review the amount.", style = MaterialTheme.typography.bodySmall)
            }
            rates?.price(selectedCurrency) == null -> {
              Text("Exchange rate unavailable", color = MaterialTheme.colorScheme.onSurfaceVariant)
              Row {
                TextButton({ retry++ }, enabled = enabled) { Text("Retry") }
                TextButton({ selectedCurrency = ReceiveCurrency.SATS }, enabled = enabled) { Text("Use sats") }
              }
            }
            input.isNotEmpty() -> Text("Enter a valid amount worth at least 1 sat.",
              color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        val window = LocalWindowInfo.current
        LaunchedEffect(Unit) {
          snapshotFlow { window.isWindowFocused }.first { it }
          focus.requestFocus()
        }
        DetailSection("Note") { WalletField("Note", note, placeholder = "Optional") }
      }
    }
    payment.error?.let { PaymentError(it) }
  }
  if (!hasRequest) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
      WalletButton(if (payment.busy) "Creating…" else if (onchain) "Create address" else "Create request",
        enabled && (onchain || amountSat != null && !loadingRates)) {
        if (onchain) {
          focusManager.clearFocus()
          deposit()
        } else if (amountSat != null) {
          val memo = note.text.toString()
          if (original == null || rates?.freshAt(System.currentTimeMillis()) == true) {
            focusManager.clearFocus()
            receive(amountSat, memo, original)
          } else {
            // Revalidate an expired quote before submitting the amount the user saw.
            scope.launch {
              refreshingQuote = true
              val updated = loadRates(original.currency)
              rates = updated
              refreshingQuote = false
              val refreshed = updated?.satoshis(original) ?: return@launch
              if (refreshed == amountSat) {
                focusManager.clearFocus()
                receive(amountSat, memo, original)
              } else {
                changedQuote = true
              }
            }
          }
        }
      }
    }
  }
}

@Composable private fun PaymentError(raw: String) {
  val message = paymentFailure(raw)
  Text(message, color = MaterialTheme.colorScheme.error)
  if (message != raw) DetailSection("Technical details") { CopyRow("Error", raw) }
}

@Composable fun RequestCard(value: String, showAddress: Boolean = false) {
  val bitmap = remember(value) {
    val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 1000, 1000,
      mapOf(EncodeHintType.MARGIN to 4, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
    Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).apply {
      val pixels = IntArray(matrix.width * matrix.height) { i -> if (matrix[i % matrix.width, i / matrix.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
      setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height)
    }.asImageBitmap()
  }
  Image(bitmap, "Payment request QR code", Modifier.fillMaxWidth().widthIn(max = 420.dp).aspectRatio(1f).background(Color.White).padding(4.dp), filterQuality = androidx.compose.ui.graphics.FilterQuality.None)
  if (showAddress) {
    SelectionContainer {
      Text(value, Modifier.fillMaxWidth(), fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center)
    }
  }
  val clipboard = LocalClipboardManager.current
  val context = LocalContext.current
  var copied by remember(value) { mutableStateOf(false) }
  LaunchedEffect(copied) {
    if (copied) {
      delay(1400)
      copied = false
    }
  }
  Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f)) {
      WalletButton(if (copied) "Copied" else "Copy", secondary = true) {
        clipboard.setText(AnnotatedString(value))
        copied = true
      }
    }
    Column(Modifier.weight(1f)) { WalletButton("Share", secondary = true) {
      context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, value) }, null))
    } }
  }
}

@Composable internal fun PendingRequest(entry: Entry) {
  if (!entry.awaitingPayment) return
  val request = entry.request?.lightningInvoice?.ifEmpty { null } ?: entry.request?.onchainAddress.orEmpty()
  if (request.isNotEmpty()) RequestCard(request, showAddress = entry.request?.lightningInvoice.isNullOrEmpty())
}

@Composable internal fun ReceiptRow(label: String, value: String) {
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(value)
  }
}

@Composable internal fun StatusLine(text: String, pending: Boolean) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    if (pending) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
    Text(text)
  }
}
