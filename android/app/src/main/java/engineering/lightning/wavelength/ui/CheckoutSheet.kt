package engineering.lightning.wavelength.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import engineering.lightning.wavelength.data.*
import engineering.lightning.wavewalletdk.client.InvoiceDetails
import engineering.lightning.wavewalletdk.client.PrepareSendResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** The merchant remains visible behind the window but never receives touches through it. */
@Composable internal fun CheckoutSheet(
  link: String, wallet: WalletUiState, payments: PaymentOperations,
  decode: suspend (String, String) -> InvoiceDetails,
  unlock: () -> Unit, confirm: (PrepareSendResult) -> Boolean, close: () -> Unit,
) {
  val visible = remember { MutableTransitionState(false).apply { targetState = true } }
  Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .46f)).imePadding(), Alignment.BottomCenter) {
    Box(Modifier.matchParentSize().clickable(interactionSource = null, indication = null,
      onClickLabel = "Close checkout", onClick = close))
    AnimatedVisibility(visible, enter = slideInVertically { it }) {
      Surface(Modifier.fillMaxWidth().statusBarsPadding(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.background) {
        Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
          verticalArrangement = Arrangement.spacedBy(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
          Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WaveMark(Modifier.size(30.dp))
            Text("Wavelength", Modifier.padding(start = 8.dp).weight(1f), fontWeight = FontWeight.SemiBold)
            Text(wallet.network.title, color = MaterialTheme.colorScheme.onSurfaceVariant,
              style = MaterialTheme.typography.labelLarge)
            IconButton(close) { Icon(Icons.Outlined.Close, "Close") }
          }
          when (wallet.phase) {
            WalletPhase.LOCKED -> {
              wallet.error?.let { Text(it) }
              WalletButton("Unlock Wavelength", onClick = unlock)
            }
            WalletPhase.SETUP, WalletPhase.BACKUP -> Text("Finish setting up your wallet in Wavelength first.")
            WalletPhase.OPENING -> StatusLine("Opening wallet", true)
            WalletPhase.ERROR -> Text("Couldn’t open the wallet. Check Wavelength.")
            WalletPhase.OPEN -> CheckoutPayment(link, wallet, payments, decode, confirm, close)
          }
          Spacer(Modifier.height(2.dp))
        }
      }
    }
  }
}

@Composable private fun CheckoutPayment(
  link: String, wallet: WalletUiState, payments: PaymentOperations,
  decode: suspend (String, String) -> InvoiceDetails,
  confirm: (PrepareSendResult) -> Boolean, close: () -> Unit,
) {
  val payment by payments.state.collectAsStateWithLifecycle()
  var request by remember { mutableStateOf<CheckoutRequest?>(null) }
  var amount by remember { mutableStateOf<Long?>(null) }
  var quote by remember { mutableStateOf<PrepareSendResult?>(null) }
  var error by remember { mutableStateOf<String?>(null) }
  var submitted by remember { mutableStateOf(false) }
  val connected = wallet.info?.serverConnected == true

  if (submitted) {
    val result = payment.result?.let { sent -> wallet.activity.find { it.id == sent.id } ?: sent }
    when {
      payment.busy -> StatusLine("Sending", true)
      payment.pending != null || payment.blocked -> {
        StatusLine("Checking payment", true)
        Text("Check Activity before trying again.")
      }
      result != null -> {
        if (result.statusLabel == "Sent") {
          Icon(Icons.Outlined.Check, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
          LaunchedEffect(result.id) { delay(1800); close() }
        }
        StatusLine(result.statusLabel, result.showsProgress)
        Text(sats(quote!!.amountSat), style = MaterialTheme.typography.headlineMedium)
        if (result.status == "failed") Text(paymentFailure(result.failureReason))
      }
      else -> Text(paymentFailure(payment.error ?: "Check Activity before trying again."))
    }
    WalletButton(if (payment.busy || payment.pending != null || result?.showsProgress == true) "Close" else "Done",
      onClick = close)
    return
  }
  if (payment.pending != null || payment.blocked || payment.busy || payment.quote != null) {
    Text("Finish the current payment in Wavelength first.")
    return
  }
  var verified by remember(link, wallet.network) { mutableStateOf<Pair<String, String>?>(null) }
  if (isLnurl(link) && verified == null) {
    key(link, wallet.network) {
      LnurlCheckout(link, wallet.network) { invoice, host -> verified = invoice to host }
    }
    return
  }
  verified?.let { Text(it.second, style = MaterialTheme.typography.titleLarge) }
  val target = verified?.let { "lightning:" + it.first } ?: link
  LaunchedEffect(target, wallet.network) {
    try {
      val resolved = CheckoutRequest.resolve(target, wallet.network, decode)
      request = resolved
      amount = resolved.amount
    } catch (e: CancellationException) { throw e }
    catch (e: Exception) { error = "Check that this payment link is valid for ${wallet.network.title} and hasn’t expired." }
  }
  val resolved = request
  val selected = amount
  val review = quote
  when {
    error != null -> Text(error!!)
    resolved == null -> StatusLine("Reading payment", true)
    selected == null -> {
      val field = remember { TextFieldState() }
      val sats = wholeSats(field.text.toString())
      AmountInput(field)
      WalletButton("Review", sats != null) { amount = sats }
    }
    !connected -> StatusLine("Connecting", true)
    review == null -> {
      StatusLine("Preparing payment", true)
      LaunchedEffect(resolved, selected) {
        try { quote = payments.checkoutQuote(resolved, selected) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = paymentFailure(e.message ?: "Couldn’t prepare this payment.") }
      }
    }
    else -> CheckoutReview(review) {
      if (!submitted) {
        submitted = confirm(review)
        if (!submitted) error = "Couldn’t confirm. Reopen this payment link."
      }
    }
  }
}

@Composable internal fun CheckoutReview(quote: PrepareSendResult, pay: () -> Unit) {
  val lightning = quote.rail != "onchain"
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
    Text(if (lightning) "Lightning invoice" else "Bitcoin address", color = muted)
    if (quote.amountSat < 100_000_000) Amount(quote.amountSat)
    else Text(sats(quote.amountSat), style = MaterialTheme.typography.headlineMedium)
    Text(if (lightning) quote.invoiceDescription.ifBlank { quote.destinationSummary } else quote.destinationSummary,
      maxLines = if (lightning) 2 else Int.MAX_VALUE,
      overflow = TextOverflow.Ellipsis, color = muted)
  }
  HorizontalDivider()
  ReceiptRow("Estimated fee", if (quote.feeKnown) sats(quote.expectedFeeSat) else "Unavailable")
  quote.creditPreview?.let {
    if (it.creditAppliedSat > 0) ReceiptRow("Credit used", sats(it.creditAppliedSat))
    if (it.creditTopupSat > 0) ReceiptRow("Credit top-up", sats(it.creditTopupSat))
  }
  if (quote.totalOutflowKnown || quote.feeKnown) ReceiptRow("Total", sats(quote.expectedTotalOutflowSat))
  if (quote.warning.isNotBlank()) Text(quote.warning, style = MaterialTheme.typography.bodySmall)
  if (quote.feeKnown && quote.expectedTotalOutflowSat > 0) {
    key(quote.sendIntentId) { HoldToPay(pay) }
  } else {
    Text("Open Send in Wavelength to review a payment without a fee estimate.")
  }
}

/** A short tap, drag outside, focus loss or second finger cancels the hold. */
@Composable private fun HoldToPay(pay: () -> Unit) {
  val focused = LocalWindowInfo.current.isWindowFocused
  val action by rememberUpdatedState(pay)
  val haptics = LocalHapticFeedback.current
  var gesture by remember { mutableStateOf<Any?>(null) }
  var progress by remember { mutableFloatStateOf(0f) }
  var accessibleReview by remember { mutableStateOf(false) }
  val current = gesture
  LaunchedEffect(current, focused) {
    progress = 0f
    if (current == null || !focused) return@LaunchedEffect
    val start = withFrameMillis { it }
    while (progress < 1f) progress = withFrameMillis { ((it - start) / 850f).coerceIn(0f, 1f) }
    if (gesture === current && focused) {
      haptics.performHapticFeedback(HapticFeedbackType.LongPress)
      action()
    }
  }
  if (accessibleReview) {
    WalletButton("Confirm payment", enabled = focused, onClick = action)
    TextButton({ accessibleReview = false }) { Text("Cancel") }
    return
  }
  Box(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(16.dp))
    .background(MaterialTheme.colorScheme.primary)
    .semantics(mergeDescendants = true) {
      role = Role.Button
      onClick("Confirm payment") { accessibleReview = true; true }
    }
    .pointerInput(focused) {
      if (!focused) return@pointerInput
      awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        gesture = Any()
        try {
          while (true) {
            val touch = awaitPointerEvent().changes.singleOrNull() ?: break
            if (touch.id != down.id || !touch.pressed || touch.isConsumed ||
              touch.position.x !in 0f..size.width.toFloat() ||
              touch.position.y !in 0f..size.height.toFloat()) break
            touch.consume()
          }
        } finally { gesture = null }
      }
    }, Alignment.Center) {
    Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(progress)
      .background(Color.Black.copy(alpha = .18f)))
    Text("Hold to pay", color = MaterialTheme.colorScheme.onPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
  }
}
