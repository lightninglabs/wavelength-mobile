package engineering.lightning.wavewalletdk.client

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// The wrapper decodes the JSON the Go facade emits. The Go DTOs carry no json
// tags, so their wire keys are the Go field names (PascalCase); each model maps
// them with @SerialName and exposes idiomatic camelCase Kotlin properties.
// Json is configured with ignoreUnknownKeys, so a model may cover a subset of
// the fields a verb returns.

/** Wallet lifecycle state reported by the daemon. */
enum class WalletState(val code: Int) {
  UNSPECIFIED(0),
  NONE(1),
  LOCKED(2),
  READY(3),
  SYNCING(4);

  companion object {
    fun fromCode(code: Int): WalletState =
      entries.firstOrNull { it.code == code } ?: UNSPECIFIED
  }
}

/** Daemon readiness snapshot (`getInfo`). */
@Serializable
data class Info(
  @SerialName("Version") val version: String = "",
  @SerialName("Commit") val commit: String = "",
  @SerialName("Network") val network: String = "",
  @SerialName("BlockHeight") val blockHeight: Long = 0,
  @SerialName("ServerConnected") val serverConnected: Boolean = false,
  @SerialName("WalletType") val walletType: String = "",
  @SerialName("WalletState") val walletStateCode: Int = 0,
  @SerialName("IdentityPubKey") val identityPubKey: String = "",
) {
  val walletState: WalletState get() = WalletState.fromCode(walletStateCode)
  val walletReady: Boolean get() = walletState == WalletState.READY
}

/** Wallet balance summary (`balance`). */
@Serializable
data class Balance(
  @SerialName("ConfirmedSat") val confirmedSat: Long = 0,
  @SerialName("PendingInSat") val pendingInSat: Long = 0,
  @SerialName("PendingOutSat") val pendingOutSat: Long = 0,
  @SerialName("CreditAvailableSat") val creditAvailableSat: Long = 0,
  @SerialName("CreditReservedSat") val creditReservedSat: Long = 0,
  /** The wallet's own money in Ark channels. It is not part of [confirmedSat]. */
  @SerialName("ChannelSat") val channelSat: Long = 0,
  /** The part of [channelSat] that can be sent over Lightning now. */
  @SerialName("ChannelSpendableSat") val channelSpendableSat: Long = 0,
  /** Set while a channel could not be read, so [channelSat] is too low. */
  @SerialName("ChannelIncomplete") val channelIncomplete: Boolean = false,
) {
  /** Money on its way in or out. */
  val pendingSat get() = pendingInSat + pendingOutSat
  /** Everything the user owns in this wallet, provider credit aside. */
  val totalSat get() = confirmedSat + pendingSat + channelSat

  /**
   * Keep the last known channel money while a channel cannot be read, so the
   * total does not drop for a moment. Everything else stays current. The total
   * can be too high until the next complete read.
   */
  fun keepingChannel(last: Balance?): Balance =
    if (!channelIncomplete || last == null) this
    else copy(channelSat = maxOf(channelSat, last.channelSat), channelSpendableSat = 0)
}

/** What the wallet does about the channel it manages for the user. */
@Serializable
data class AutomaticChannelStatus(
  /** Whether this wallet and its swap service support channels. */
  @SerialName("Available") val available: Boolean = false,
  @SerialName("Enabled") val enabled: Boolean = false,
  // A newer SDK may report more steps. All of them are work in progress, and
  // the JSON decoder falls back to this default for a name it does not know.
  @SerialName("State") val state: State = State.SETTING_UP,
  /** The smallest balance that opens a channel. */
  @SerialName("RequiredBalanceSat") val requiredBalanceSat: Long = 0,
  /** Blocks until an open channel is published on chain, or zero without one. */
  @SerialName("BlocksUntilOnChain") val blocksUntilOnChain: Long = 0,
  /** Explains [State.RETRYING]. For support, not for display. */
  @SerialName("LastError") val lastError: String = "",
) {
  @Serializable
  enum class State {
    @SerialName("off") OFF,
    @SerialName("needs_balance") NEEDS_BALANCE,
    @SerialName("waiting_for_funds") WAITING_FOR_FUNDS,
    @SerialName("waiting_for_refresh") WAITING_FOR_REFRESH,
    @SerialName("setting_up") SETTING_UP,
    @SerialName("ready") READY,
    @SerialName("refreshing") REFRESHING,
    @SerialName("moving_on_chain") MOVING_ON_CHAIN,
    @SerialName("turning_off") TURNING_OFF,
    @SerialName("retrying") RETRYING,
  }
}

/** Wallet readiness + pending activity (`status`). */
@Serializable
data class Status(
  @SerialName("Ready") val ready: Boolean = false,
  @SerialName("Unlocked") val unlocked: Boolean = false,
  @SerialName("Network") val network: String = "",
  @SerialName("Balance") val balance: Balance = Balance(),
  @SerialName("PendingCount") val pendingCount: Long = 0,
)

/** Fresh recovery words for backup before wallet initialization. */
@Serializable
data class GenerateSeedResult(
  @SerialName("Mnemonic") val mnemonic: List<String> = emptyList(),
)

/** Result of creating or importing a wallet (`createWallet`). */
@Serializable
data class CreateWalletResult(
  @SerialName("Mnemonic") val mnemonic: List<String> = emptyList(),
  @SerialName("EncipheredSeed") val encipheredSeed: String? = null,
  @SerialName("IdentityPubKey") val identityPubKey: String = "",
  @SerialName("RecoveryRan") val recoveryRan: Boolean = false,
)

/** Result of unlocking a wallet (`unlockWallet`). */
@Serializable
data class UnlockWalletResult(
  @SerialName("IdentityPubKey") val identityPubKey: String = "",
)

/** One activity entry from the wallet stream (`subscribe`) or list view. */
@Serializable
data class Entry(
  @SerialName("ID") val id: String = "",
  @SerialName("Kind") val kind: String = "",
  @SerialName("Status") val status: String = "",
  @SerialName("AmountSat") val amountSat: Long = 0,
  @SerialName("FeeSat") val feeSat: Long = 0,
  @SerialName("Counterparty") val counterparty: String = "",
  @SerialName("CreatedAt") val createdAt: String = "",
  @SerialName("UpdatedAt") val updatedAt: String = "",
  @SerialName("Note") val note: String = "",
  @SerialName("FailureReason") val failureReason: String = "",
  @SerialName("FailureCode") val failureCode: String = "",
  @SerialName("Cursor") val cursor: Long = 0,
  @SerialName("Progress") val progress: EntryProgress? = null,
  @SerialName("Request") val request: EntryRequest? = null,
)

/** Durable lifecycle metadata used to correlate and present activity. */
@Serializable
data class EntryProgress(
  @SerialName("Phase") val phase: String = "",
  @SerialName("PhaseLabel") val phaseLabel: String = "",
  @SerialName("Preimage") val preimage: String = "",
  @SerialName("PaymentHash") val paymentHash: String = "",
  @SerialName("Txid") val txid: String = "",
  @SerialName("VTXOOutpoint") val vtxoOutpoint: String = "",
  @SerialName("ConfirmationHeight") val confirmationHeight: Long = 0,
)

/** Original request retained by the wallet, including receive invoices. */
@Serializable
data class EntryRequest(
  @SerialName("Type") val type: String = "",
  @SerialName("LightningInvoice") val lightningInvoice: String = "",
  @SerialName("PaymentHash") val paymentHash: String = "",
  @SerialName("OnchainAddress") val onchainAddress: String = "",
  @SerialName("ArkAddress") val arkAddress: String = "",
)

/** A Lightning invoice to receive into the wallet, plus its initial entry. */
@Serializable
data class ReceiveResult(
  @SerialName("Invoice") val invoice: String = "",
  @SerialName("Entry") val entry: Entry = Entry(),
  @SerialName("ReceiptReference") val receiptReference: ReceiptReference? = null,
)

/** A fresh on-chain boarding address to deposit into, plus its initial entry. */
@Serializable
data class DepositResult(
  @SerialName("Address") val address: String = "",
  @SerialName("Entry") val entry: Entry = Entry(),
)

/**
 * A quote for an outbound payment. Show the fee, then dispatch the quote with
 * [WalletClient.send] using the single-use [sendIntentId]. The fee is only known
 * up front when [feeKnown] is true.
 */
@Serializable
data class PrepareSendResult(
  @SerialName("SendIntentID") val sendIntentId: String = "",
  @SerialName("AmountSat") val amountSat: Long = 0,
  @SerialName("ExpectedFeeSat") val expectedFeeSat: Long = 0,
  @SerialName("FeeKnown") val feeKnown: Boolean = false,
  @SerialName("ExpectedTotalOutflowSat") val expectedTotalOutflowSat: Long = 0,
  @SerialName("Rail") val rail: String = "",
  @SerialName("QuoteStatus") val quoteStatus: String = "",
  @SerialName("DestinationSummary") val destinationSummary: String = "",
  @SerialName("PaymentHash") val paymentHash: String = "",
  @SerialName("Warning") val warning: String = "",
  @SerialName("TotalOutflowKnown") val totalOutflowKnown: Boolean = false,
  @SerialName("InvoiceDescription") val invoiceDescription: String = "",
  @SerialName("ExpiresAtUnix") val expiresAtUnix: Long = 0,
  @SerialName("SelectedOutpoints") val selectedOutpoints: List<String> = emptyList(),
  @SerialName("CreditPreview") val creditPreview: CreditPreview? = null,
)

/**
 * The result of dispatching a prepared send. [actualAmountSat] is what actually
 * left the wallet, which matters for a sweep-all send where the amount is the
 * swept total rather than a requested figure.
 */
@Serializable
data class SendResult(
  @SerialName("Entry") val entry: Entry = Entry(),
  @SerialName("ActualAmountSat") val actualAmountSat: Long = 0,
)

/** Which slice of wallet state [WalletClient.list] returns. */
enum class ListView(val wire: String) {
  ACTIVITY("activity"),
  VTXOS("vtxos"),
  ONCHAIN("onchain"),
}

/**
 * A unified wallet view. It is a tagged union: read the field named by [view]
 * and treat the others as null.
 */
@Serializable
data class ListResult(
  @SerialName("View") val view: String = "activity",
  @SerialName("Activity") val activity: ActivityList? = null,
  @SerialName("VTXOs") val vtxos: VTXOInventory? = null,
  @SerialName("Onchain") val onchain: OnchainHistory? = null,
)

/** The merged activity stream (sends, receives, deposits, exits). */
@Serializable
data class ActivityList(
  @SerialName("Entries") val entries: List<Entry> = emptyList(),
  @SerialName("Total") val total: Long = 0,
  @SerialName("HasMore") val hasMore: Boolean = false,
  @SerialName("NextCursor") val nextCursor: String = "",
)

/** Current rows for a bounded range of transitions. IDs may repeat. */
@Serializable
data class ActivityBatch(
  @SerialName("high_water") val highWater: Long,
  @SerialName("next_cursor") val nextCursor: Long,
  @SerialName("has_more") val hasMore: Boolean,
  val entries: List<Entry>,
)

/** The live VTXO inventory. */
@Serializable
data class VTXOInventory(
  @SerialName("VTXOs") val vtxos: List<WalletVTXO> = emptyList(),
  @SerialName("Total") val total: Long = 0,
)

/** The wallet-facing view of one VTXO. */
@Serializable
data class WalletVTXO(
  @SerialName("Outpoint") val outpoint: String = "",
  @SerialName("AmountSat") val amountSat: Long = 0,
  @SerialName("Status") val status: String = "",
  @SerialName("BatchExpiry") val batchExpiry: Int = 0,
  @SerialName("RelativeExpiry") val relativeExpiry: Long = 0,
  @SerialName("CommitmentTxid") val commitmentTxid: String = "",
)

/** The on-chain transaction history (boarding, sweeps, leave outputs). */
@Serializable
data class OnchainHistory(
  @SerialName("Txs") val txs: List<OnchainTx> = emptyList(),
  @SerialName("Total") val total: Long = 0,
  @SerialName("HasMore") val hasMore: Boolean = false,
)

/** The wallet-facing view of one on-chain transaction. */
@Serializable
data class OnchainTx(
  @SerialName("Txid") val txid: String = "",
  @SerialName("Kind") val kind: String = "",
  @SerialName("AmountSat") val amountSat: Long = 0,
  @SerialName("FeeSat") val feeSat: Long = 0,
  @SerialName("Status") val status: String = "",
  @SerialName("ConfirmationHeight") val confirmationHeight: Int = 0,
  @SerialName("CreatedAt") val createdAt: String = "",
  @SerialName("Description") val description: String = "",
)

/**
 * The outcome of an exit. [path] is "cooperative" (the operator admitted a
 * cooperative leave; [queuedOutpoints] echoes the selection) or "unilateral"
 * (a forced unroll job started; [actorId] owns it).
 */
@Serializable
data class ExitResult(
  @SerialName("Path") val path: String = "",
  @SerialName("Cooperative") val cooperative: Boolean = false,
  @SerialName("QueuedOutpoints") val queuedOutpoints: List<String> = emptyList(),
  @SerialName("Created") val created: Boolean = false,
  @SerialName("ActorID") val actorId: String = "",
)

/**
 * The phase of an exit job. [found] is false when no job exists for the
 * outpoint (not an error). [status] is pending / materializing / csv_pending /
 * sweeping / completed / failed.
 */
@Serializable
data class ExitStatusResult(
  @SerialName("Progress") val progress: ExitProgress? = null,
  @SerialName("CSV") val csv: ExitCSV? = null,
  @SerialName("Fees") val fees: ExitFees? = null,
  @SerialName("Found") val found: Boolean = false,
  @SerialName("Status") val status: String = "",
  @SerialName("SweepTxid") val sweepTxid: String = "",
  @SerialName("LastError") val lastError: String = "",
)

/** Credit is provider-held value, separate from the wallet balance. */
@Serializable
data class CreditPreview(
  @SerialName("MustUseCredit") val mustUseCredit: Boolean = false,
  @SerialName("CreditAppliedSat") val creditAppliedSat: Long = 0,
  @SerialName("CreditShortfallSat") val creditShortfallSat: Long = 0,
  @SerialName("CreditTopupSat") val creditTopupSat: Long = 0,
  @SerialName("ArkFundingSat") val arkFundingSat: Long = 0,
) {
  /** The swap service can also report a payment that needs no credit. */
  val usesCredit get() = creditAppliedSat > 0 || creditTopupSat > 0
}


@Serializable data class ExitFeeEstimate(
  @SerialName("Outpoint") val outpoint: String,
  @SerialName("AmountSat") val amountSat: Long,
  @SerialName("EstimatedFeeSat") val estimatedFeeSat: Long,
  @SerialName("BelowDustWarning") val belowDust: Boolean,
)

@Serializable data class ExitBatchResult(
  @SerialName("Results") val results: List<ExitBatchInput> = emptyList(),
  @SerialName("Destination") val destination: String = "",
  @SerialName("ActivityID") val activityId: String = "",
)

@Serializable data class ExitBatchInput(
  @SerialName("Outpoint") val outpoint: String,
  @SerialName("Outcome") val outcome: String,
  @SerialName("Error") val error: String = "",
)


@Serializable data class RefreshResult(
  @SerialName("QueuedOutpoints") val outpoints: List<String> = emptyList(),
  @SerialName("FeeEstimate") val feeEstimate: RefreshEstimate? = null,
)
@Serializable data class RefreshEstimate(
  @SerialName("TotalFeeSat") val totalFeeSat: Long? = null,
  @SerialName("EstimateError") val error: String = "",
)
@Serializable data class RefreshObservation(
  @SerialName("Complete") val complete: Boolean,
  @SerialName("RetryAllowed") val retryAllowed: Boolean = false,
  @SerialName("ConfirmedCount") val confirmed: Int = 0,
  @SerialName("ConfirmedAmountSat") val confirmedSat: Long = 0,
  @SerialName("RemainingOutpoints") val remaining: List<String> = emptyList(),
  @SerialName("RemainingAmountSat") val remainingSat: Long = 0,
  @SerialName("CompletedAtUnix") val completedAtUnix: Long? = null,
)

@Serializable
data class NotificationFeedGrant(
  val source: String,
  @SerialName("grant_id") val grantId: String,
  @SerialName("subscriber_pubkey") val subscriberPubkey: String? = null,
  @SerialName("subscriber_signature") val subscriberSignature: String? = null,
  @SerialName("event_classes") val eventClasses: Int? = null,
  @SerialName("expires_at_unix") val expiresAt: Long? = null,
  val remove: Boolean = false,
)

@Serializable
data class NotificationFeedResult(
  @SerialName("grant_id") val grantId: String,
  @SerialName("feed_token") val feedToken: String,
  @SerialName("expires_at_unix") val expiresAt: Long,
)
