package engineering.lightning.wavelength.data

import engineering.lightning.wavewalletdk.client.AutomaticChannelStatus
import engineering.lightning.wavewalletdk.client.AutomaticChannelStatus.State
import engineering.lightning.wavewalletdk.client.Balance

/** How far the user got with the one-time offer on the home screen. */
enum class PureLightningOffer {
  /** Nothing happened yet that makes the offer useful. */
  NONE,
  /** A payment used provider credit, which Pure Lightning would avoid. */
  USEFUL,
  /** The user said "Not now" or upgraded. */
  DISMISSED,
  /** Pure Lightning worked once. From then on it stays out of sight. */
  SETTLED,
}

/** A line on the home screen, until Pure Lightning works for the first time or when money moves on-chain. */
sealed interface PureLightningRow {
  data object SettingUp : PureLightningRow
  data class Waiting(val reason: String) : PureLightningRow
  data class MovingOnChain(val amountSat: Long) : PureLightningRow
  data object Failed : PureLightningRow
}

/**
 * What the app shows about Pure Lightning, worked out from the wallet's own
 * report. The app stores only two things: whether to offer it, and that it
 * worked once.
 */
data class PureLightning(
  val status: AutomaticChannelStatus? = null,
  val offer: PureLightningOffer = PureLightningOffer.NONE,
) {
  /** Settings hides the row when the wallet's provider doesn't support it. */
  val offered get() = status != null && (status.available || status.enabled)
  val on get() = status?.enabled == true
  /** Turning off takes a while: the wallet first closes its channel. */
  val turningOff get() = status != null && !status.enabled && status.state != State.OFF

  fun showsOffer(balance: Balance?) = offer == PureLightningOffer.USEFUL && balance != null &&
    status != null && status.available && !status.enabled && status.state == State.OFF &&
    balance.confirmedSat >= status.requiredBalanceSat

  /**
   * Counts all money, also what is still arriving: it can be on its way back
   * from a channel that just closed.
   */
  fun needsMoreBalance(balance: Balance) = status != null && balance.totalSat < status.requiredBalanceSat

  fun row(balance: Balance?): PureLightningRow? = when {
    status?.state == State.MOVING_ON_CHAIN -> PureLightningRow.MovingOnChain(balance?.channelSat ?: 0)
    offer == PureLightningOffer.SETTLED -> null
    else -> when (status?.state) {
      State.SETTING_UP -> PureLightningRow.SettingUp
      State.WAITING_FOR_FUNDS -> PureLightningRow.Waiting("Starts after your funds confirm")
      State.WAITING_FOR_REFRESH -> PureLightningRow.Waiting("Starts after your balance refreshes")
      State.RETRYING -> if (failedToStart(balance)) PureLightningRow.Failed else null
      else -> null
    }
  }

  /**
   * The wallet retries a failed step. Without money set up for Lightning the
   * step was the start, unless the amount could not be read yet.
   */
  fun failedToStart(balance: Balance?) = on && status?.state == State.RETRYING &&
    balance != null && balance.channelSat == 0L && !balance.channelIncomplete

  /** Names money that is not in the balance yet or cannot be sent right now. */
  fun balanceNote(balance: Balance?): String? {
    if (balance?.channelIncomplete == true && balance.channelSat == 0L) return "Part of your balance is still loading"
    val moving = (row(balance) as? PureLightningRow.MovingOnChain)?.amountSat ?: 0
    return if (moving > 0) "${sats(moving)} moving on-chain" else null
  }
}
