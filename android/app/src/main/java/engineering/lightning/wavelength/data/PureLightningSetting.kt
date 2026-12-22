package engineering.lightning.wavelength.data

import engineering.lightning.wavewalletdk.client.AutomaticChannelStatus

/**
 * Reads and changes the setting. A change makes every read that overlaps it
 * stale, so only a read that saw no change is used.
 */
internal class PureLightningSetting(
  private val read: suspend () -> AutomaticChannelStatus?,
  private val submit: suspend (Boolean) -> AutomaticChannelStatus,
) {
  private var changes = 0
  private var readAt = 0

  /**
   * Read the state while the setting is on. While it is off, one answer is
   * enough until [again]: it asks the swap service whether to offer the setting.
   * Null means there is nothing newer than [known].
   */
  suspend fun refresh(known: AutomaticChannelStatus?, again: Boolean = false): AutomaticChannelStatus? {
    if (!again && readAt == changes && known != null && !known.enabled &&
      known.state == AutomaticChannelStatus.State.OFF) return null
    val started = changes
    val status = read()
    if (status == null || started != changes) return null
    readAt = started
    return status
  }

  /**
   * The wallet can store the choice and still fail to answer. Counting the
   * change either way makes the next read ask again.
   */
  suspend fun change(enabled: Boolean): AutomaticChannelStatus {
    changes++
    return try { submit(enabled) } finally { changes++ }
  }
}
