package engineering.lightning.wavelength.data

import engineering.lightning.wavewalletdk.client.ActivityList
import engineering.lightning.wavewalletdk.client.Entry
import java.time.Instant
import java.util.UUID

data class ActivityHistoryState(
  val sessionId: UUID = UUID.randomUUID(),
  val entries: List<Entry> = emptyList(),
  val loaded: Boolean = false,
  val nextCursor: String? = null,
  val loading: Boolean = false,
  val failed: Boolean = false,
  val oldestLoaded: Instant? = null,
  val boardingOverlayId: String? = null,
)

internal sealed interface ActivityItem {
  val key: String

  data class Payment(val entry: Entry) : ActivityItem { override val key = "activity:${entry.id}" }
  data class Refresh(val receipt: CompletedRefresh) : ActivityItem { override val key = "refresh:${receipt.id}" }
}

/** Present local receipts within the loaded range without altering the native cursor. */
internal fun activityItems(history: ActivityHistoryState, receipts: List<CompletedRefresh>): List<ActivityItem> {
  val entries = visibleActivity(history.entries)
  val endReached = history.loaded && history.nextCursor == null
  val visibleReceipts = receipts.filter { receipt ->
    endReached || receipt.completedAtUnix?.let { seconds ->
      history.oldestLoaded?.let { Instant.ofEpochSecond(seconds) >= it } == true
    } == true
  }.sortedWith(compareByDescending<CompletedRefresh> { it.completedAtUnix }.thenBy { it.id })
  return buildList {
    var index = 0
    val first = entries.firstOrNull()
    if (first != null && first.id == history.boardingOverlayId) {
      add(ActivityItem.Payment(first))
      index++
    }
    for (receipt in visibleReceipts) {
      val date = receipt.completedAtUnix?.let(Instant::ofEpochSecond)
      while (index < entries.size && (date == null || entryTime(entries[index]) >= date)) {
        add(ActivityItem.Payment(entries[index++]))
      }
      add(ActivityItem.Refresh(receipt))
    }
    for (entry in entries.drop(index)) add(ActivityItem.Payment(entry))
  }
}

private fun entryTime(entry: Entry): Instant = runCatching { Instant.parse(entry.createdAt) }.getOrDefault(Instant.MIN)

/** The wallet session serializes reads and publishes one immutable view of this history. */
internal class ActivityHistory {
  private data class Row(val entry: Entry) {
    val created: Instant = entryTime(entry)
  }

  private val order = compareByDescending<Row> { it.created }.thenBy { it.entry.id }
  private val canonical = mutableMapOf<String, Row>()
  private var oldest: Row? = null
  private var overlay: Entry? = null
  var state = ActivityHistoryState()
    private set

  fun loading() { state = state.copy(loading = true, failed = false) }
  fun finish(failed: Boolean) { state = state.copy(loading = false, failed = failed) }

  fun append(page: ActivityList, requested: String?) {
    val next = page.nextCursor.takeIf { page.hasMore }
    check(!page.hasMore || (!next.isNullOrEmpty() && next != requested)) {
      "Activity returned an invalid continuation"
    }
    if (requested == null) replaceOverlay(page.entries)
    page.entries.filterNot(::isBoardingOverlay).forEach { entry ->
      val row = Row(entry)
      canonical[entry.id] = row
      if (oldest?.let { order.compare(it, row) < 0 } != false) oldest = row
    }
    state = state.copy(loaded = true, nextCursor = next, oldestLoaded = oldest?.created)
    publishEntries()
  }

  /** Rows below the loaded range will be returned by a later history page. */
  fun mergeChanges(updates: List<Entry>) {
    var changed = false
    updates.forEach { entry ->
      val row = Row(entry)
      if (entry.id in canonical || (state.loaded && state.nextCursor == null) ||
        oldest?.let { order.compare(row, it) <= 0 } == true || overlay?.id == entry.id
      ) {
        canonical[entry.id] = row
        if (entry.id == overlay?.id) overlay = null
        changed = true
      }
    }
    if (changed) publishEntries()
  }

  fun updateOverlay(head: List<Entry>) {
    val previous = overlay
    replaceOverlay(head)
    if (previous != overlay) publishEntries()
  }

  private fun replaceOverlay(head: List<Entry>) {
    val observed = head.firstOrNull(::isBoardingOverlay)?.takeUnless { it.id in canonical }
    // The SDK stamps this transient row with the time of each observation.
    if (observed?.id != overlay?.id || observed?.amountSat != overlay?.amountSat) overlay = observed
  }

  private fun entries(): List<Entry> = buildList {
    overlay?.takeUnless { it.id in canonical }?.let { add(it) }
    addAll(canonical.values.sortedWith(order).map { it.entry })
  }

  private fun publishEntries() {
    state = state.copy(entries = entries(), boardingOverlayId = overlay?.id?.takeUnless(canonical::containsKey))
  }

  // Same predicate as the native projector. Confirmed boarding can share the ID.
  private fun isBoardingOverlay(entry: Entry): Boolean {
    val progress = entry.progress ?: return false
    return entry.kind == "deposit" && entry.status == "pending" &&
      progress.phase == "waiting_for_confirmation" &&
      progress.txid.isEmpty() && progress.confirmationHeight == 0L
  }

  companion object {
    const val PAGE_SIZE = 30L
  }
}
