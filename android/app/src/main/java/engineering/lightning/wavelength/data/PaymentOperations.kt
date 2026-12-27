package engineering.lightning.wavelength.data

import android.util.AtomicFile
import engineering.lightning.wavewalletdk.client.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.File
import java.time.Instant

@Serializable
data class PendingPayment(
  val kind: String,
  val amountSat: Long,
  val note: String,
  val startedAt: Long,
  val existingIds: List<String>,
  val intentId: String = "",
  val paymentHash: String = "",
  val requestId: String = "",
  val receiptConsentEpoch: String? = null,
  val destination: String = "",
  val selectedOutpoints: List<String> = emptyList(),
  val balanceSweep: Boolean = false,
  val recipientSat: Long? = null,
  val checks: Int = 0,
  val exactIntentOnly: Boolean = false,
  val fiatAmount: FiatRequestAmount? = null,
) {
  fun matches(entry: Entry): Boolean {
    if (entry.id in existingIds || entry.creditTopup || kotlin.math.abs(entry.amountSat) != amountSat) return false
    val created = runCatching { Instant.parse(entry.createdAt).epochSecond }.getOrNull() ?: return false
    if (created < startedAt) return false
    return when (kind) {
      "send" -> entry.kind in setOf("send", "exit") && ((intentId.isNotBlank() && entry.id == intentId) ||
        (!exactIntentOnly && paymentHash.isNotEmpty() && entry.paymentHash == paymentHash) ||
        (entry.kind == "exit" && destination.isNotEmpty() && entry.request?.onchainAddress == destination &&
          entry.progress?.vtxoOutpoint in selectedOutpoints))
      "receive" -> requestId.isEmpty() && entry.kind == "receive" && entry.note == note && !entry.request?.lightningInvoice.isNullOrBlank()
      else -> false
    }
  }
}

@Serializable data class PaymentLedger(val version: Int, val pending: PendingPayment? = null,
  val unresolved: List<PendingPayment> = emptyList())

interface PaymentJournal {
  fun read(): PaymentLedger
  fun write(value: PaymentLedger)
}

/** The previous format stored one nullable PendingPayment directly. */
internal fun decodePaymentLedger(bytes: String): PaymentLedger {
  val json = Json { ignoreUnknownKeys = true }
  val record = json.parseToJsonElement(bytes)
  if (record == JsonNull) return PaymentLedger(2)
  if ("version" !in record.jsonObject) return PaymentLedger(2, json.decodeFromJsonElement<PendingPayment>(record))
  val ledger = json.decodeFromJsonElement<PaymentLedger>(record)
  if (ledger.version == 2) return ledger
  require(ledger.version == 1) { "Unsupported payment journal version." }
  // Older builds allowed another send to the same invoice. A completed second
  // send may already be absent from the journal. Its Activity hash proves too little.
  val archived = ledger.unresolved.map {
    if (it.kind == "send" && it.paymentHash.isNotBlank()) it.copy(exactIntentOnly = true) else it
  }
  val pending = ledger.pending?.let { attempt ->
    if (archived.any { it.exactIntentOnly && it.paymentHash == attempt.paymentHash })
      attempt.copy(exactIntentOnly = true) else attempt
  }
  return PaymentLedger(2, pending, archived)
}

class FilePaymentJournal(file: File) : PaymentJournal {
  private val file = AtomicFile(file)
  override fun read(): PaymentLedger {
    if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return PaymentLedger(2)
    return decodePaymentLedger(file.readFully().toString(Charsets.UTF_8))
  }
  override fun write(value: PaymentLedger) {
    val bytes = Json.encodeToString(PaymentLedger.serializer(), value).toByteArray()
    val out = file.startWrite()
    try { out.write(bytes); out.fd.sync(); file.finishWrite(out) }
    catch (error: Throwable) { file.failWrite(out); throw error }
  }
}

/** Small native boundary, also used to test accepted-but-response-lost dispatch. */
interface PaymentGateway {
  suspend fun entries(): List<Entry>
  suspend fun prepare(terms: SendTerms): PrepareSendResult
  suspend fun send(intentId: String): SendResult
  suspend fun receive(amount: Long, note: String, requestId: String): ReceiveResult
  suspend fun lookupReceive(requestId: String): ReceiveResult?
  suspend fun deposit(): DepositResult
}

class NativePaymentGateway(private val client: WalletClient, private val limits: () -> CreditLimits = { CreditLimits() }) : PaymentGateway {
  override suspend fun entries() = client.list(limit = 1000).activity?.entries ?: error("Activity unavailable")
  override suspend fun prepare(terms: SendTerms) = limits().let {
    val dest = terms.destination
    client.prepareSend(invoice = dest.value.takeIf { dest.lightning }, onchainAddress = dest.value.takeUnless { dest.lightning },
      amountSat = terms.amountSat, note = terms.note, maxFeeSat = terms.maxFeeSat, sweepAll = terms.maximum && !dest.lightning,
      maxAmount = terms.maximum && dest.lightning, maxCreditSat = it.use, maxCreditTopupSat = it.topup)
  }
  override suspend fun send(intentId: String) = client.send(intentId)
  override suspend fun receive(amount: Long, note: String, requestId: String) =
    client.receiveLightning(amount, note, requestId)
  override suspend fun lookupReceive(requestId: String) = client.lookupReceive(requestId)
  override suspend fun deposit() = client.newDepositAddress()
}

data class PaymentUiState(
  val pending: PendingPayment? = null,
  val unresolved: List<PendingPayment> = emptyList(),
  val busy: Boolean = false,
  val blocked: Boolean = false,
  val quote: PrepareSendResult? = null,
  val quotedFiat: FiatRequestAmount? = null,
  val balanceSweep: Boolean = false,
  val result: Entry? = null,
  val request: String = "",
  val error: String? = null,
)

class PaymentOperations(
  private val scope: CoroutineScope,
  private val gateway: PaymentGateway,
  private val journal: PaymentJournal,
  private val allowed: () -> Boolean,
  private val onEntry: (Entry) -> Unit,
  private val network: WalletNetwork = WalletNetwork.SIGNET,
  private val receiptConsentEpoch: () -> String? = { null },
  private val saveReceiveFiat: (Entry, FiatRequestAmount) -> Unit = { _, _ -> },
  private val enroll: (PendingPayment, ReceiveResult) -> Unit = { _, _ -> },
) {
  private val mutable = MutableStateFlow(try { journal.read().let { PaymentUiState(pending = it.pending, unresolved = it.unresolved) } }
    catch (_: Exception) { PaymentUiState(blocked = true, error = "Payment tracking is unreadable. Do not send again until it is recovered.") })
  val state = mutable.asStateFlow()

  fun clearPresentation() {
    if (!mutable.value.busy) mutable.update { it.copy(quote = null, quotedFiat = null, result = null, request = "", error = if (it.blocked) it.error else null) }
  }

  /** Maximum quotes are bound to the exact draft and displayed before review. */
  suspend fun maximumQuote(terms: SendTerms): PrepareSendResult {
    check(allowed()) { "Unlock this wallet before calculating the amount." }
    check(state.value.pending == null && !state.value.blocked) { "Check the pending payment first." }
    if (terms.destination.lightning) require(network.acceptsInvoice(terms.destination.value)) {
      "Use a ${network.title} Lightning invoice."
    }
    require(terms.maximum && terms.amountSat == 0L && terms.destination.requestedSat == null)
    return gateway.prepare(terms)
  }

  fun reviewMaximum(quote: PrepareSendResult) {
    if (!allowed() || state.value.busy || state.value.pending != null || state.value.blocked) return
    mutable.update { it.copy(quote = quote, quotedFiat = null, balanceSweep = quote.rail == "onchain", error = null) }
  }

  fun prepare(rawInvoice: String, note: String, amountSat: Long = 0, maximum: Boolean = false,
    maxFeeSat: Long = 0, fiatAmount: FiatRequestAmount? = null) = launch {
    val dest = SendDestination.parse(rawInvoice)
    if (dest.lightning) require(network.acceptsInvoice(dest.value)) { "Use a ${network.title} Lightning invoice." }
    require(!maximum || (amountSat == 0L && dest.requestedSat == null)) { "Use the requested amount." }
    val requested = dest.requestedSat ?: amountSat
    require(requested in 0..MAX_SAT && maxFeeSat in 0..MAX_SAT && (dest.lightning || maximum || requested > 0)) { "Enter an amount in sats." }
    require(fiatAmount == null || (dest.lightning && dest.requestedSat == null && !maximum && requested > 0)) {
      "Fiat entry requires an amountless Lightning invoice."
    }
    val quote = gateway.prepare(SendTerms(dest, requested, maximum, maxFeeSat, note.trim()))
    require(fiatAmount == null || quote.amountSat == requested) { "The payment amount changed. Review it again." }
    mutable.update { it.copy(quote = quote, quotedFiat = fiatAmount, balanceSweep = maximum && !dest.lightning, result = null, error = null) }
  }

  /** Keep an external preview local to its sheet, outside the regular Send draft. */
  internal suspend fun checkoutQuote(request: CheckoutRequest, amount: Long): PrepareSendResult {
    check(allowed() && !state.value.busy && !state.value.blocked && state.value.pending == null) {
      "Finish the current payment in Wavelength first."
    }
    require(amount in 1..MAX_SAT && (request.amount == null || amount == request.amount))
    val target = request.destination
    require(!target.lightning || network.acceptsInvoice(target.value))
    val supplied = if (target.lightning && request.amount != null) 0L else amount
    val quote = gateway.prepare(SendTerms(target, supplied, false, 0, ""))
    require(quote.amountSat == amount && quote.sendIntentId.isNotBlank()) { "The payment amount changed. Review it again." }
    return quote
  }

  /** Only a completed hold can pass the sheet's exact preview to the shared journal. */
  internal fun confirmCheckout(quote: PrepareSendResult): Boolean {
    val current = state.value
    if (!allowed() || current.busy || current.pending != null || current.blocked || current.quote != null) return false
    mutable.update { it.copy(result = null, balanceSweep = false) }
    launch { dispatch(quote) }
    return true
  }

  fun send() = launch {
    dispatch(mutable.value.quote ?: error("Review the payment first."))
  }

  private suspend fun dispatch(quote: PrepareSendResult) {
    require(quote.expiresAtUnix == 0L || Instant.now().epochSecond < quote.expiresAtUnix) { "Quote expired. Review again." }
    check(quote.paymentHash.isBlank() || state.value.unresolved.none {
      it.kind == "send" && it.paymentHash == quote.paymentHash
    }) { "This invoice already has a payment in Payment checks. Check it before paying again." }
    val pending = PendingPayment("send", quote.amountSat, "", Instant.now().epochSecond,
      gateway.entries().map { it.id }, quote.sendIntentId, quote.paymentHash,
      destination = quote.destinationSummary, selectedOutpoints = quote.selectedOutpoints,
      balanceSweep = mutable.value.balanceSweep,
      recipientSat = if (mutable.value.balanceSweep && quote.feeKnown) quote.amountSat - quote.expectedFeeSat else null)
    check(allowed()) { "Unlock this wallet before confirming." }
    persist(pending)
    try {
      val result = gateway.send(quote.sendIntentId)
      onEntry(result.entry)
      mutable.update { it.copy(result = result.entry, quote = null) }
      persist(null)
    } catch (error: Exception) {
      if (error.message?.startsWith("send rejected before dispatch:") == true) persist(null)
      throw error
    }
  }

  fun receive(amount: Long, note: String, fiatAmount: FiatRequestAmount? = null) = launch {
    require(amount > 0) { "Enter an amount in sats." }
    val pending = PendingPayment("receive", amount, note.trim(), Instant.now().epochSecond, emptyList(),
      requestId = java.util.UUID.randomUUID().toString(), receiptConsentEpoch = receiptConsentEpoch(), fiatAmount = fiatAmount)
    persist(pending)
    finishReceive(pending, gateway.receive(amount, pending.note, pending.requestId))
  }

  private fun finishReceive(pending: PendingPayment, result: ReceiveResult) {
    val warning = try {
      if (pending.receiptConsentEpoch != null && pending.receiptConsentEpoch == receiptConsentEpoch()) {
        enroll(pending, result)
      }
      null
    } catch (error: CancellationException) {
      throw error
    } catch (_: Exception) {
      "Invoice ready. Payment notification enrollment failed."
    }
    // A display-only label cannot block an invoice that already exists.
    pending.fiatAmount?.let { runCatching { saveReceiveFiat(result.entry, it) } }
    onEntry(result.entry)
    persist(null)
    mutable.update { it.copy(result = result.entry, request = result.invoice, error = warning) }
  }

  suspend fun checkPending() {
    val pending = state.value.pending
    if (state.value.busy || !allowed() || state.value.blocked || (pending == null && state.value.unresolved.isEmpty())) return
    if (pending == null || pending.requestId.isEmpty()) {
      val entries = gateway.entries()
      if (allowed() && !state.value.busy && state.value.pending == pending) reconcile(entries)
      return
    }
    val result = gateway.lookupReceive(pending.requestId)
    if (state.value.pending != pending || state.value.busy || !allowed()) return
    if (result != null) finishReceive(pending, result)
    else {
      persist(null)
      mutable.update { it.copy(error = it.error ?: "No active request was found. Try again.") }
    }
  }

  fun deposit() = launch {
    val result = gateway.deposit()
    mutable.update { it.copy(request = result.address) }
  }

  /** Read-only recovery. Never redispatch an ambiguous operation. */
  fun reconcile(entries: List<Entry>) {
    if (mutable.value.busy || mutable.value.blocked) return
    val current = state.value
    val pending = current.pending
    val attempts = current.unresolved + listOfNotNull(pending)
    fun evidence(attempt: PendingPayment): Entry? = entries.singleOrNull { attempt.matches(it) }
      ?.takeIf { entry -> attempts.count { it.matches(entry) } == 1 }
    val unresolved = current.unresolved.filter { evidence(it) == null }
    val match = pending?.let(::evidence)
    val next = when {
      match != null -> null
      pending?.kind == "send" && pending.checks < 2 -> pending.copy(checks = pending.checks + 1)
      else -> pending
    }
    if (next == pending && unresolved == current.unresolved) return
    try {
      persist(next, unresolved)
      if (match != null) {
        onEntry(match)
        mutable.update { it.copy(result = match, quote = null,
          request = if (pending?.kind == "receive") match.request?.lightningInvoice.orEmpty() else "", error = null) }
      }
    } catch (error: Exception) { mutable.update { it.copy(error = error.message) } }
  }

  fun startSeparatePayment() {
    val current = state.value
    val pending = current.pending ?: return
    if (!allowed() || current.busy || current.blocked || pending.kind != "send" || pending.checks < 2) return
    try {
      persist(null, current.unresolved + pending)
      clearPresentation()
    } catch (error: Exception) { mutable.update { it.copy(error = error.message) } }
  }

  private fun persist(value: PendingPayment?, unresolved: List<PendingPayment> = state.value.unresolved) {
    journal.write(PaymentLedger(2, value, unresolved))
    mutable.update { it.copy(pending = value, unresolved = unresolved) }
  }

  private fun launch(action: suspend () -> Unit) {
    if (!allowed() || mutable.value.busy || mutable.value.blocked || mutable.value.pending != null) return
    mutable.update { it.copy(busy = true, error = null) }
    scope.launch {
      try { action() }
      catch (error: CancellationException) { throw error }
      catch (error: Exception) { mutable.update { it.copy(error = error.message ?: "Request failed") } }
      finally {
        mutable.update { it.copy(busy = false) }
        // A response may have been lost after the daemon committed activity.
        runCatching { checkPending() }
      }
    }
  }
}
