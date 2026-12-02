package engineering.lightning.wavelength.data

import engineering.lightning.wavewalletdk.client.RefreshObservation
import engineering.lightning.wavewalletdk.client.WalletVTXO
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonTransformingSerializer

@Serializable internal data class RefreshReceipt(
  val outpoints: List<String>,
  val amountSat: Long,
  val id: String? = null,
  val completion: CompletedRefresh? = null,
) {
  /** Settled receipts cannot go back into the pending selection as their old inputs age. */
  fun settledObservation() = completion?.let {
    RefreshObservation(complete = true, confirmed = outpoints.size, confirmedSat = it.amountSat,
      completedAtUnix = it.completedAtUnix)
  }
}

/** The time records confirmation of the last consuming round, when known. */
@Serializable data class CompletedRefresh(val id: String, val amountSat: Long, val completedAtUnix: Long?)

@Serializable internal data class RefreshLedger(
  val current: RefreshReceipt? = null,
  val completed: List<CompletedRefresh> = emptyList(),
) {
  /** Persist completion and move it into history in the same journal write. */
  fun reconcile(observation: RefreshObservation?, observedAtUnix: Long): RefreshLedger {
    val receipt = current ?: return this
    if (receipt.completion != null || observation?.complete != true) return this
    val completion = CompletedRefresh(receipt.id ?: "legacy",
      observation.confirmedSat.takeIf { it > 0 } ?: receipt.amountSat,
      observation.completedAtUnix?.takeIf { it > 0 } ?: observedAtUnix.takeIf { receipt.id != null })
    return copy(current = receipt.copy(completion = completion), completed = completed + completion)
  }
}

private object RefreshLedgerSerializer : JsonTransformingSerializer<RefreshLedger>(RefreshLedger.serializer()) {
  override fun transformDeserialize(element: JsonElement): JsonElement = when {
    element == JsonNull -> JsonObject(emptyMap())
    element is JsonObject && ("outpoints" in element || "amountSat" in element) -> JsonObject(mapOf("current" to element))
    else -> element
  }
}

/** An explicit retry may only preview outputs the wallet classifies as available. */
internal fun RefreshObservation.retrySelection(receipt: RefreshReceipt): List<String>? {
  if (complete) return emptyList()
  return remaining.takeIf { retryAllowed && it.isNotEmpty() && it.all(receipt.outpoints::contains) }
}

internal fun refreshJournal(directory: File) =
  FundJournal(File(directory, "refresh.json"), RefreshLedgerSerializer, RefreshLedger())

internal val RefreshObservation?.label: String get() = when {
  this == null -> "Checking status"
  complete -> "Complete"
  retryAllowed && confirmed > 0 -> "Partially refreshed"
  retryAllowed -> "Not completed"
  else -> "In progress"
}

internal data class RefreshExpiryGroup(val label: String, val amountSat: Long)

/** Estimate expiry using Bitcoin's ten-minute target interval. */
internal fun refreshExpiryGroups(funds: List<WalletVTXO>, height: Long): List<RefreshExpiryGroup> {
  return funds.groupBy { fund ->
    val blocks = fund.batchExpiry - height
    val hours = (blocks + 3) / 6
    when {
      fund.status == "expired" -> -1L
      fund.batchExpiry <= 0 || height <= 0 -> Long.MAX_VALUE
      blocks <= 0 -> -1L
      blocks < 6 -> 0L
      hours < 24 -> hours
      else -> ((blocks + 72) / 144) * 24
    }
  }.toSortedMap().map { (hours, group) ->
    val label = when (hours) {
      -1L -> "Expired"
      0L -> "In less than an hour"
      1L -> "In about 1 hour"
      24L -> "In about 1 day"
      Long.MAX_VALUE -> "Expiry unavailable"
      else -> if (hours < 24) "In about $hours hours" else "In about ${hours / 24} days"
    }
    RefreshExpiryGroup(label, group.sumOf { it.amountSat })
  }
}
